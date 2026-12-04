"""Отрицательные сквозные примеры через настоящий CLI и HTTP, без записи конфигураций."""
import copy
import json
from pathlib import Path
import tempfile
import zipfile

from compose_seed import SeedError, require
from seed_http import capture_import
from validate_compose_seed import ROOT


def negative_checks(run):
    issued = run.api('POST', '/api/settings/personal-access-tokens', dict(name='Compose seed negative checks',
        scopes=['components:write', 'components:read', 'design-systems:read'], ttlSeconds=3600))
    token_id, secret = issued['token']['id'], issued['secret']
    previous_secret = run.pat
    run.pat = secret
    results = []
    try:
        package = ROOT / 'local-dev/design-system/components'
        meta = json.loads((package / 'meta.json').read_bytes())
        cli = ROOT / 'frontend-kt/cli/build/install/cli-jvm/bin/dsbuilder'
        link = f'dsbuilder://projects/{run.project_id}/design-systems/{run.system_id}?version=draft&platform=compose'
        cases = [('unknown-property', 'basic-button', 'unknownProperties'),
                 ('unknown-state', 'basic-button', 'unknownStates'),
                 ('missing-token', 'basic-button', 'unresolvedTokens'),
                 ('missing-style', 'avatar', 'unresolvedComponentStyles'),
                 ('rejected', 'basic-button', 'rejected')]
        for name, appearance, field in cases:
            with tempfile.TemporaryDirectory(prefix='seed-negative-') as directory:
                root = Path(directory)
                entry = copy.deepcopy(next(e for e in meta['components'] if e['styleName'] == appearance))
                config = json.loads((package / entry['config']).read_bytes())
                props = config.setdefault('props', {})
                if name == 'unknown-property':
                    props['__seed_unknown_property'] = dict(type='float', value=1)
                elif name == 'unknown-state':
                    props['backgroundColor'] = dict(type='color', default='surface.default.accent',
                        states=[dict(state=['__seed_unknown_state'], value='#FF0000')])
                elif name == 'missing-token':
                    props['backgroundColor'] = dict(type='color', default='__seed_missing_token')
                elif name == 'missing-style':
                    props['badgeStyle'] = dict(type='component_style', value='__seed_missing_style')
                else:
                    entry['componentName'] = '__seed_unknown_component'
                entry['config'] = 'case_config.json'
                (root / 'meta.json').write_text(json.dumps(dict(name='negative', components=[entry])))
                (root / entry['config']).write_text(json.dumps(config))
                with capture_import(run.base) as (proxy, responses):
                    env = dict(run.env, DSBUILDER_API_URL=proxy, DSBUILDER_API_KEY=secret)
                    try:
                        run.command('negative-' + name, [cli, 'components', 'push', '--from', root,
                                                        '--platform', 'compose', '--design-system', link], env=env)
                    except SeedError:
                        # Выбранный Core может отвергнуть запрос целиком ещё до отчёта импорта.
                        pass
                sentinel = dict(zip([c[0] for c in cases], ['__seed_unknown_property', '__seed_unknown_state',
                    '__seed_missing_token', '__seed_missing_style', '__seed_unknown_component']))[name]
                results.append(dict(case=name, expectedField=field, responses=responses))
                (run.directory / 'negative-results.json').write_text(json.dumps(results, ensure_ascii=False, indent=2))
                require(responses and any((r['status'] == 200 and r['body'].get(field))
                    or (r['status'] == 422 and sentinel in json.dumps(r['body'])) for r in responses),
                    f'Отрицательный пример {name} не обнаружен сервером')
        # Непустую, но недопустимую версию CLI передаёт серверу: проверяем именно отказ публикации.
        with tempfile.TemporaryDirectory(prefix='seed-invalid-plugin-') as directory:
            archive_path = Path(directory) / 'invalid.zip'
            with zipfile.ZipFile(run.env['COMPOSE_PREVIEW_PLUGIN_ZIP']) as source, zipfile.ZipFile(archive_path, 'w') as target:
                for info in source.infolist():
                    raw = source.read(info)
                    if info.filename == 'preview-plugin.json':
                        manifest = json.loads(raw); manifest['version'] = 'invalid-version'
                        raw = json.dumps(manifest).encode()
                    target.writestr(info, raw)
            with capture_import(run.base, ('/plugin-builds',)) as (proxy, responses):
                try:
                    run.command('negative-plugin-version', ['./publish-preview-plugin.sh', '--platform', 'compose',
                        '--channel', 'dev', '--from', archive_path], env=dict(run.env, GATEWAY_URL=proxy))
                except SeedError:
                    pass
                else:
                    raise SeedError('Штатная публикация приняла недопустимую версию ZIP')
            require(responses and any(r['status'] == 400 and 'PLUGIN_MANIFEST_INVALID' in json.dumps(r['body']) for r in responses),
                    'Не подтверждён серверный отказ PLUGIN_MANIFEST_INVALID')
            results.append(dict(case='invalid-plugin-version', responses=responses))
        (run.directory / 'negative-results.json').write_text(json.dumps(results, ensure_ascii=False, indent=2))
        return dict(checked=len(results), cases=[r['case'] for r in results])
    finally:
        run.pat = previous_secret
        run.api('DELETE', '/api/settings/personal-access-tokens/' + token_id)
