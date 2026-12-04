"""Сверка исходных конфигураций и значений темы с обратным чтением."""
import json
from pathlib import Path

from apply_theme_values import FILES
from compose_seed import canonical, preview_matrix, require, expand_theme_exceptions


def verify_theme(directory, tokens, values, exception_document=None, references=None):
    exceptions = expand_theme_exceptions(exception_document) if exception_document else {}
    excluded = set()
    definitions = {token['id']: token for token in tokens}
    actual = {}
    for item in values:
        if item['platform'] == 'android' and item['tokenId'] in definitions:
            definition = definitions[item['tokenId']]
            key = definition['type'], definition['name'], item.get('mode')
            # API отдаёт вычисленный HEX и отдельно исходную ссылку/структуру.
            # Сверяем источник, а не зависимое от палитры представление.
            value = item.get('sourceValue', [item['paletteRef']] if item.get('paletteRef') else item['value'])
            value = value if isinstance(value, list) else [value]
            require(key not in actual or actual[key] == value, f'Неоднозначное значение темы {key}')
            actual[key] = value
    count = 0
    for token_type, file in FILES.items():
        expected = json.loads((directory / 'android' / (file + '.json')).read_bytes())
        for name, value in expected.items():
            mode = None
            if name.startswith(('light.', 'dark.')):
                mode, name = name.split('.', 1)
            key = token_type, name, mode
            normalized = value if isinstance(value, list) else [value]
            if key in exceptions:
                group = exceptions[key]
                require(normalized == group['expectedValue'], f'Изменилось исходное значение исключения {key}')
                candidates = [t for t in tokens if t['name'] == name and t['type'] == group['serverType']]
                require(len(candidates) == 1 and candidates[0]['enabled'] is False,
                        f'Исключённый токен перестал быть отключённым color: {key}')
                require(references is not None and name not in references, f'Исключённый токен используется: {key}')
                require((group['serverType'], name, mode) in actual, f'Нет серверного токена исключения {key}')
                excluded.add(key)
                continue
            require(key in actual, f'Отсутствует Android-токен {key}; ожидалось {normalized}')
            require(actual[key] == normalized, f'Значение Android-токена {key}: {actual[key]} != {normalized}')
            count += 1
    require(excluded == set(exceptions), 'Устаревшие исключения темы')
    return dict(checked=count, excluded=[dict(type=t, name=n, mode=m, reason=exceptions[t, n, m]['reason']) for t, n, m in sorted(excluded)])


def scalar(value):
    if isinstance(value, str):
        try:
            return json.loads(value)
        except (ValueError, TypeError):
            return value
    return value


def normalize_property(prop):
    result = {}
    for key, value in prop.items():
        if key == 'type':
            # common/native codec хранит цвет и градиент одним семейством значений.
            result[key] = 'paint' if value in ('gradient', 'color') else ('number' if value in ('float', 'integer') else value)
        elif key in ('value', 'default', 'alpha', 'adjustment'):
            result['value' if key in ('value', 'default') else key] = scalar(value)
        elif key == 'states' and value:
            # Контракт импорта: для повторов одного набора состояний побеждает последняя запись.
            states = {}
            for state in value:
                names = tuple(sorted(canonical(s) for s in state['state']))
                states[names] = dict(state=list(names), value=scalar(state['value']),
                    **({'alpha': scalar(state['alpha'])} if 'alpha' in state else {}))
            result[key] = [states[names] for names in sorted(states)]
        elif key not in ('id', 'states'):
            result[key] = value
    return result


def resolved_props(config, combination):
    result = dict(config.get('props', {}))
    by_id = {v['id']: v for v in config.get('variations', [])}
    def chain(variation, seen):
        require(variation['id'] not in seen, 'Цикл при обратном чтении вариации')
        parent = variation.get('parent')
        ancestors = chain(by_id[parent], seen | {variation['id']}) if parent is not None else []
        return ancestors + [variation]
    selected = []
    for variant in by_id.values():
        ancestors = chain(variant, set())
        bindings = {b['name']: b['value'] for v in ancestors for b in v.get('binding', [])}
        if all(combination.get(k) == v for k, v in bindings.items()):
            selected.append((len(bindings), len(ancestors), variant))
    def apply_view(node):
        for name, view in node.get('view', {}).items():
            bindings = {b['name']: b['value'] for b in view.get('binding', [])}
            if not bindings:
                bindings = {'view': name}
            if all(combination.get(k) == v for k, v in bindings.items()):
                result.update(view.get('props', {}))
    apply_view(config)
    # Вложенный view более специфичной вариации перекрывает view предка.
    for _, _, variant in sorted(selected, key=lambda x: (x[0], x[1])):
        result.update(variant.get('props', {}))
        apply_view(variant)
    return {k: normalize_property(v) for k, v in result.items()}


def verify_bindings(expected, obtained, label):
    wanted = {b['name']: b for b in expected.get('bindings', [])}
    got = {b['name']: b for b in obtained.get('bindings', [])}
    require(len(got) == len(obtained.get('bindings', [])), f'Повтор привязки {label}')
    for name, binding in wanted.items():
        require(name in got, f'Потеря привязки {label}/{name}')
        actual = dict(got[name]); source = dict(binding)
        # Порядок значений enum не является порядком применения стилей кодека.
        for item in (source, actual):
            if 'values' in item:
                item['values'] = sorted(item['values'], key=lambda x: json.dumps(x))
        require(source == actual, f'Изменена привязка или defaultValue {label}/{name}: {source} != {actual}')
    extra = got.keys() - wanted.keys()
    require(extra <= {'view'}, f'Неожиданные привязки {label}: {extra}')
    if 'view' not in wanted:
        inferred = {name for node in [expected, *expected.get('variations', [])] for name in node.get('view', {})}
        if inferred:
            require('view' in got and set(got['view'].get('values', [])) == inferred
                    and got['view'].get('defaultValue') is None, f'Изменена неявная цветовая схема {label}')
        elif 'view' in extra:
            # ds-service создаёт техническое singleton-оформление для компонента без цветовой оси.
            require(got['view'].get('values') == ['default']
                    and got['view'].get('defaultValue') in (None, 'default'),
                    f'Неожиданная техническая цветовая схема {label}')


def verify_configurations(expected_dir, actual_dir):
    expected_meta = json.loads((expected_dir / 'meta.json').read_bytes())
    actual_meta = json.loads((actual_dir / 'meta.json').read_bytes())
    actual = {(canonical(e['componentName']), e['styleName']): e for e in actual_meta['components']}
    expected_keys = {(canonical(e['componentName']), e['styleName']) for e in expected_meta['components']}
    require(set(actual) == expected_keys, f'Состав оформлений изменился: {sorted(set(actual) ^ expected_keys)}')
    checked = 0
    for entry in expected_meta['components']:
        key = canonical(entry['componentName']), entry['styleName']
        expected = json.loads((expected_dir / entry['config']).read_bytes())
        obtained = json.loads((actual_dir / actual[key]['config']).read_bytes())
        verify_bindings(expected, obtained, key)
        for combination in preview_matrix(expected):
            wanted, got = resolved_props(expected, combination), resolved_props(obtained, combination)
            # Native `value` — общий тип; API уточняет его по параметру Core.
            # Значения, состояния, alpha и adjustment при этом сравниваются полностью.
            for name, value in wanted.items():
                if value.get('type') == 'value' and name in got:
                    value.pop('type')
                    got[name].pop('type', None)
            require(wanted == got, f'Потеря значений {key}, {combination}: '
                    f'{[(k, v, got.get(k)) for k, v in wanted.items() if got.get(k) != v][:3]}')
            checked += 1
    return dict(configurations=len(expected_keys), combinations=checked)


def verify_preview_binding(response, published, manifest):
    require(response['metaSha256'] == manifest['core']['apiMetaSha256'], 'API подменил Core preview')
    require(all(response['coreRelease'][k] == manifest['core'][k] for k in ('libraryId', 'platform', 'version')),
            'API вернул другой Core')
    require(response['buildId'] == manifest['preview']['build']
            and published['version'] == manifest['preview']['build'], 'API вернул другую сборку')
    require(published['apiMetaSha256'] == manifest['core']['apiMetaSha256'], 'Опубликована другая API-мета')
