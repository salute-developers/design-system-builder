"""Offline checks shared by the two packaged seeds."""
import json

from compose_seed import require


def tokens(root):
    path = root / 'backend-kt/ds-service/feature-tokens/src/main/resources/token-definitions.json'
    return {entry['name'] for entry in json.loads(path.read_bytes())}


def objects(value):
    if isinstance(value, dict):
        yield value
        for child in value.values():
            yield from objects(child)
    elif isinstance(value, list):
        for child in value:
            yield from objects(child)


def verify_token(name, known, component):
    require(name in known, f'{component}: неизвестный токен {name}')


def verify_compose(root, components, metadata):
    from compose_seed import canonical
    known = tokens(root)
    typography = {name.partition('.')[2] for name in known if name.startswith('screen-')}
    # Вложенные стили сохраняют исходные имена (например, xs.has-button у логической оси).
    styles = {}
    for item in components:
        segments = set()
        for axis in item['config'].get('variations', []):
            for variant in axis['values']:
                segments.add(variant['name'])
                if variant.get('authoredId'):
                    segments.add(variant['authoredId'].split('.')[-1])
        styles[item['styleName']] = segments
    core = {canonical(item['componentName']): {p['id'] for p in item['params']} for item in metadata}
    for entry in components:
        name = entry['componentName']
        properties = core.get(canonical(name))
        require(properties is not None, f'{name}: компонент отсутствует в Compose Core')
        for node in objects(entry['config']):
            props = node.get('properties') or node.get('invariants')
            if not isinstance(props, dict):
                continue
            for key, prop in props.items():
                require(key in properties, f'{name}: неизвестное свойство {key}')
                kind = prop['type']
                for binding in [prop, *(prop.get('states') or [])]:
                    for value in (binding.get('value'), binding.get('default')):
                        if not isinstance(value, str):
                            continue
                        if kind == 'component_style':
                            target, *parts = value.split('.')
                            require(target in styles and all(part in styles[target] for part in parts),
                                    f'{name}: неизвестный стиль {value}')
                        elif kind in ('color', 'gradient', 'shape', 'shadow', 'typography'):
                            verify_token(value, typography if kind == 'typography' else known, name)
