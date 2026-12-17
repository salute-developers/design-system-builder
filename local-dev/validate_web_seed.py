"""Проверка Web-сида по комплектным метаданным без запуска сервисов."""
import json
from pathlib import Path
import zipfile

from compose_seed import digest, require
from seed_checks import objects, tokens, verify_token

ROOT = Path(__file__).resolve().parents[1]
RESOURCES = 'backend-kt/ds-service/feature-components/src/main/resources'


def state_names(item):
    value = item.get('state')
    if not value:
        return ()
    return tuple(sorted(value)) if isinstance(value, list) else (value,)


def verify_variations(component):
    name = component['name']
    axes = component.get('variations', [])
    styles = {axis['name']: {s['name'] for s in axis['styles']} for axis in axes}
    require(len(styles) == len(axes), f'{name}: повтор вариации')
    for binding in component.get('propertyVariations', []):
        require(binding['variation'] in styles, f'{name}: неизвестная вариация {binding}')
    for appearance in component['appearances']:
        declared = set(appearance.get('variations', styles))
        require(declared <= styles.keys(), f'{name}: неизвестные вариации {declared - styles.keys()}')
        for axis, values in appearance.get('values', {}).items():
            require(axis in declared and values.keys() <= styles[axis], f'{name}: неверные стили {axis} {list(values)}')
        for axis, style in appearance.get('defaults', {}).items():
            require(axis in declared and style in styles[axis], f'{name}: неизвестный стиль {axis}.{style}')
        for combination in appearance.get('combinations', []):
            for axis, style in combination['styles'].items():
                require(style in styles.get(axis, ()), f'{name}: неизвестный стиль {axis}.{style}')


def verify(seed, requirements, metadata, manifest, known):
    core = {item['componentName']: item['params'] for item in metadata}
    names = {component['name'] for component in seed['components']}
    require(names and len(names) == len(seed['components']), 'Пустой набор или повтор компонента')
    require(names == set(requirements['properties']), 'Состав компонентов отличается от требований')
    require(names <= set(manifest['components']), f"Нет превью: {sorted(names - set(manifest['components']))}")
    for component in seed['components']:
        name = component['name']
        verify_variations(component)
        require(name in core, f'{name}: компонент отсутствует в Web Core')
        properties = {p['id']: p['type'] for p in core[name]}
        params = {(p['id'], 'web', p['paramName']) for p in core[name] if 'paramName' in p}
        states = {(p['id'], state_names(p)) for p in core[name]}
        for key, expected in requirements['properties'][name].items():
            require(properties.get(key) == expected, f'{name}: несовместимое свойство {key}, ожидается {expected}')
        for item in objects(component):
            for field in ('prop', 'property'):
                if field in item:
                    require(item[field] in properties, f'{name}: неизвестное свойство {item[field]}')
            if 'prop' in item and state_names(item):
                require((item['prop'], state_names(item)) in states, f'{name}: неизвестное состояние {item}')
            for adjustment in item.get('adjust', []):
                ref = item['prop'], adjustment['platform'], adjustment['param']
                require(ref in params, f'{name}: неизвестный параметр поправки {ref}')
            if 'token' in item:
                verify_token(item['token'], known, name)
    pairs = set()
    for edge in seed['dependencies']:
        pair = edge['parent'], edge['child']
        require(set(pair) <= names and pair not in pairs and edge['type'] in ('compose', 'reuse'),
                f'Некорректная зависимость {edge}')
        pairs.add(pair)


def check(root=ROOT):
    resources = root / RESOURCES
    raw = (resources / 'component-seeds.json').read_bytes()
    requirements = json.loads((resources / 'web-seed-requirements.json').read_bytes())
    require(digest(raw) == requirements['seedSha256'], 'Неверный SHA-256 component-seeds.json')
    seed = json.loads(raw)
    with zipfile.ZipFile(root / 'local-dev/web-preview/preview-web-plugin.zip') as archive:
        manifest = json.loads(archive.read('preview-plugin.json'))
        meta = archive.read('api-meta.json')
    require(manifest['platform'] == manifest['coreRelease']['platform'] == 'web' and
            digest(meta) == manifest['apiMetaSha256'], 'Некорректный архив Web Core')
    verify(seed, requirements, json.loads(meta), manifest, tokens(root))
    return seed, manifest


if __name__ == '__main__':
    data, plugin = check()
    print(f"Web Core {plugin['coreRelease']['version']}, компонентов: {len(data['components'])}")
