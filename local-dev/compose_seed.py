"""Чистые операции над закреплёнными ресурсами Compose-сида (без backend и сети)."""
import hashlib
import io
import json
from pathlib import Path, PurePosixPath
import zipfile
import unicodedata


class SeedError(ValueError):
    """Нарушение проверяемого контракта набора ресурсов."""


def require(condition, message):
    if not condition:
        raise SeedError(message)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def encode(value):
    return (json.dumps(value, ensure_ascii=False, indent=4) + '\n').encode()


def canonical(name):
    # StateNames.canonical в ds-service: lowercase().filter(Char::isLetterOrDigit).
    return ''.join(c for c in name.lower() if unicodedata.category(c).startswith('L') or unicodedata.category(c) == 'Nd')


def safe_path(root, relative):
    path = PurePosixPath(relative)
    require(not path.is_absolute() and '..' not in path.parts and '\\' not in relative,
            f'Небезопасный путь: {relative}')
    resolved = (root / relative).resolve()
    require(resolved.is_relative_to(root.resolve()), f'Путь вне каталога: {relative}')
    return resolved


def archive_files(raw, kind):
    with zipfile.ZipFile(io.BytesIO(raw)) as archive:
        files = {}
        for entry in archive.infolist():
            name = entry.filename
            if entry.is_dir() or name.startswith('__MACOSX/'):
                continue
            safe_path(Path('/seed'), name)
            if kind == 'components':
                included = '/' not in name and (name == 'meta.json' or name.endswith('_config.json'))
            else:
                included = name.startswith('android/') and name.endswith('.json')
            if included:
                require(name not in files, f'Повтор файла архива: {name}')
                require(entry.file_size <= 16_000_000, f'Слишком большой файл: {name}')
                files[name] = archive.read(entry)
        require(files, f'Пустой архив {kind}')
        return files


def tree_hash(files):
    return digest(json.dumps({k: digest(v) for k, v in sorted(files.items())},
                             sort_keys=True, separators=(',', ':')).encode())


def apply_adaptation(files, adaptation):
    require(adaptation['schemaVersion'] == 1, 'Неподдерживаемая версия адаптации')
    require(tree_hash(files) == adaptation['sourceTreeSha256'], 'Исходное дерево не соответствует адаптации')
    result = dict(files)
    for index, operation in enumerate(adaptation['operations']):
        name, pointer = operation['file'], operation['path']
        require(operation.get('reason'), f'Операция {index}: отсутствует причина')
        require(name in result, f'Операция {index}: отсутствует {name}')
        doc = json.loads(result[name])
        segments = [s.replace('~1', '/').replace('~0', '~') for s in pointer.split('/')[1:]]
        require(pointer.startswith('/') and segments, f'Некорректный JSON Pointer: {pointer}')
        parent = doc
        try:
            for segment in segments[:-1]:
                parent = parent[int(segment)] if isinstance(parent, list) else parent[segment]
            key = int(segments[-1]) if isinstance(parent, list) else segments[-1]
            require(parent[key] == operation['expected'], f'{name}{pointer}: исходное значение изменилось')
            if operation['op'] == 'remove':
                del parent[key]
            elif operation['op'] == 'replace':
                parent[key] = operation['value']
            elif operation['op'] == 'rename':
                destination = operation['to']
                require(isinstance(parent, dict) and destination not in parent,
                        f'{name}{pointer}: конфликт назначения {destination}')
                parent[destination] = parent.pop(key)
            else:
                raise SeedError(f'Неизвестная операция: {operation["op"]}')
        except (KeyError, IndexError, TypeError, ValueError) as error:
            raise SeedError(f'Операция {index}, {name}{pointer}: {error}') from error
        result[name] = encode(doc)
    return result


def coverage(metadata, package, exceptions):
    names = {}
    for component in metadata:
        name = component['componentName']
        key = canonical(name)
        require(key not in names, f'Неоднозначное имя Core: {name}')
        names[key] = name
    styles, configured = set(), set()
    for entry in package['components']:
        key = canonical(entry['componentName'])
        require(key in names, f'Компонент вне Core: {entry["componentName"]}')
        pair = key, entry['styleName']
        require(pair not in styles, f'Повтор оформления: {pair}')
        styles.add(pair)
        configured.add(key)
    excluded = set()
    for entry in exceptions:
        key = canonical(entry['component'])
        require(entry.get('reason', '').strip(), f'Нет причины исключения {key}')
        require(key in names and key not in configured, f'Устаревшее исключение {entry["component"]}')
        require(key not in excluded, f'Повтор исключения {entry["component"]}')
        excluded.add(key)
    missing = names.keys() - configured - excluded
    require(not missing, f'Нет конфигураций/исключений: {sorted(names[k] for k in missing)}')
    return dict(coreCount=len(names), configurationCount=len(styles),
                covered=sorted(names[k] for k in configured), excluded=exceptions)


def preview_matrix(config):
    bindings = config.get('bindings', [])
    defaults = {binding['name']: binding.get('defaultValue') for binding in bindings}
    require(all(v is not None for v in defaults.values()), 'Нет значения по умолчанию вариации')
    allowed = {b['name']: ([False, True] if b.get('type') == 'boolean' else b['values']) for b in bindings}
    # Native codec допускает неявную цветовую схему из ключей view без bindings[].
    # Ей не выдумывается default: отдельно проверяем отсутствие выбора и все объявленные views.
    view_names = {name for node in [config, *config.get('variations', [])] for name in node.get('view', {})}
    if view_names and 'view' not in allowed:
        allowed['view'] = sorted(view_names)
    variants = {v['id']: v for v in config.get('variations', [])}
    require(len(variants) == len(config.get('variations', [])), 'Повтор идентификатора вариации')
    combinations = set()

    def add(values):
        combination = dict(defaults, **values)
        require(all(k in allowed and v in allowed[k] for k, v in combination.items()),
                f'Неизвестное значение привязки: {values}')
        combinations.add(tuple(sorted(combination.items())))

    def inherited(variant, seen):
        require(variant['id'] not in seen, 'Цикл наследования вариаций')
        parent = variant.get('parent')
        require(parent is None or parent in variants, f'Неизвестный родитель: {parent}')
        values = inherited(variants[parent], seen | {variant['id']}) if parent is not None else {}
        values.update({b['name']: b['value'] for b in variant.get('binding', [])})
        return values

    add({})
    for binding in bindings:
        for value in allowed[binding['name']]:
            add({binding['name']: value})
    def add_views(node, inherited_bindings):
        for name, view in node.get('view', {}).items():
            values = {b['name']: b['value'] for b in view.get('binding', [])}
            if not values and 'view' in allowed:
                values = {'view': name}
            add(dict(inherited_bindings, **values))
    add_views(config, {})
    for variant in variants.values():
        values = inherited(variant, set())
        add(values)
        add_views(variant, values)
    return [dict(combination) for combination in sorted(combinations)]


def check_warning_result(result):
    require(result.get('type') == 'success', f'Ошибка превью: {result}')
    # Начальный список допустимых информационных предупреждений намеренно пуст.
    require(not result.get('warnings'), f'Предупреждения превью: {result.get("warnings")}')


def expand_theme_exceptions(document):
    require(document['schemaVersion'] == 1, 'Неподдерживаемая версия исключений темы')
    result = {}
    for group in document['groups']:
        require(group['type'] == 'gradient' and group['serverType'] == 'color'
                and group['requireDisabled'] is True and group['requireUnused'] is True,
                'Исключения разрешены только для отключённых неиспользуемых градиентов-заглушек')
        require(group.get('reason') and group['names'] and group['modes'], 'Неполное исключение темы')
        require(group['expectedValue'] == [dict(kind='linear', locations=[0, 1], colors=['#FFFFFF', '#000000'], angle=90)],
                'Исключение не является согласованной чёрно-белой заглушкой')
        for name in group['names']:
            for mode in group['modes']:
                require(mode in ('dark', 'light'), f'Неподдержанный режим исключения: {mode}')
                key = group['type'], name, mode
                require(key not in result, f'Повтор исключения темы: {key}')
                result[key] = group
    return result


def config_strings(directory):
    strings = set()
    def visit(value):
        if isinstance(value, str):
            strings.add(value)
        elif isinstance(value, dict):
            for item in value.values():
                visit(item)
        elif isinstance(value, list):
            for item in value:
                visit(item)
    for path in directory.glob('*_config.json'):
        visit(json.loads(path.read_bytes()))
    return strings
