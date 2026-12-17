"""Полная проверка стартовых компонентов Web в отдельном проекте Docker Compose."""
import argparse
import json
import re
import urllib.request
from pathlib import Path
import tempfile
import uuid

from check_compose_seed import Run
from compose_seed import canonical, require, safe_path
from validate_compose_seed import write_report
from validate_web_seed import ROOT, check, state_names


def verify_export(seed, entries):
    expected = {(canonical(item['name']), style['name']) for item in seed['components'] for style in item['appearances']}
    actual = {(canonical(item['componentName']), item['styleName']) for item in entries}
    require(expected == actual and len(entries) == len(expected),
            f'Расхождение экспорта: отсутствуют {sorted(expected - actual)}, лишние {sorted(actual - expected)}')


def check_bindings(label, items, props):
    for item in items:
        if 'token' not in item:
            continue
        prop = props.get(item['prop'], {})
        actual = prop.get('default', prop.get('value'))
        if state_names(item):
            actual = next((s['value'] for s in prop.get('states', []) if state_names(s) == state_names(item)), None)
        require(actual == item['token'], f'{label}: ожидалось {item}, получено {actual}')


def verify_links(seed, directory, entries):
    paths = {(canonical(item['componentName']), item['styleName']): item['config'] for item in entries}
    for component in seed['components']:
        for appearance in component['appearances']:
            key = canonical(component['name']), appearance['name']
            config = json.loads(safe_path(directory, paths[key]).read_bytes())
            groups = {}
            for variant in config.get('variations', []):
                bindings = tuple(sorted((b['name'], json.dumps(b['value']) if isinstance(b['value'], bool)
                                         else b['value']) for b in variant['binding']))
                groups.setdefault(bindings, {}).update(variant.get('props', {}))
            check_bindings(key, appearance.get('invariants', []), config.get('props', {}))
            for axis, styles in appearance.get('values', {}).items():
                for style, items in styles.items():
                    check_bindings((key, axis, style), items, groups.get(((axis, style),), {}))
            for item in appearance.get('combinations', []):
                bindings = tuple(sorted(item['styles'].items()))
                check_bindings((key, bindings), [item], groups.get(bindings, {}))


def verify_library(seed, out, manifests):
    # Вложенные компоненты экспортируются из каталога родителя, Skeleton имеет несколько имён.
    parents = {edge['child']: edge['parent'] for edge in seed['dependencies'] if edge['type'] == 'compose'}
    index = (out / 'index.d.ts').read_text()
    for component in seed['components']:
        name = component['name']
        module = parents.get(name, name)
        require(f"export * from './components/{module}'" in index, f'Пакет не экспортирует {module}')
        declarations = (out / 'components' / module / 'index.d.ts').read_text()
        exports = {item.strip() for group in re.findall(r'export \{([^}]+)\}', declarations)
                   for item in group.split(',')}
        expected = set(manifests.get(name, {}).get('exports', [name]))
        require(expected <= exports, f'{name}: отсутствуют экспорты {sorted(expected - exports)}')


class WebRun(Run):
    platform = 'web'

    def files(self):
        self.data, self.plugin = check()
        self.names = sorted(item['name'] for item in self.data['components'])
        matrix = [dict(component=item['name'], style=item['appearances'][0]['name'], combinations=[{}])
                  for item in self.data['components']]
        (self.directory / 'matrix.json').write_text(json.dumps(matrix))
        return dict(core=self.plugin['coreRelease'], plugin=self.plugin['version'], components=self.names)

    def publish(self):
        self.command('bootstrap', ['./backend-kt/bootstrap-base.sh'])
        # Создание ДС требует обе платформы. Для Compose достаточно регистрации Core.
        self.command('publish-web', ['./publish-preview-plugin.sh', '--platform', 'react', '--channel', 'dev',
                                      '--from', self.env['WEB_PREVIEW_PLUGIN_ZIP'], '--register-core'])
        self.command('publish-compose', ['./publish-preview-plugin.sh', '--platform', 'compose', '--channel', 'dev',
                                         '--from', self.env['COMPOSE_PREVIEW_PLUGIN_ZIP'], '--register-core'])
        self.login()
        self.project_id = self.api('GET', '/api/projects')[0]['id']
        prefix = f'/api/projects/{self.project_id}/design-systems'
        self.system_id = self.api('POST', prefix, dict(name=self.project, projectName=self.project))['id']
        self.ds = prefix + '/' + self.system_id
        self.tenant_id = self.api('POST', self.ds + '/tenants', dict(name='Web theme'))['id']
        self.preview = self.api('GET', self.ds + '/preview/web?version=draft')
        url = self.preview['pluginUrl'].rstrip('/') + '/preview-plugin.json'
        with urllib.request.urlopen(url, timeout=60) as response:
            require(json.load(response) == self.plugin, 'В API опубликован другой Web-плагин')
        releases = self.api('GET', self.ds + '/core-settings')['context']['coreReleases']
        web = next(item for item in releases if item['platform'] == 'web')
        require(web['metaSha256'] == self.plugin['apiMetaSha256'] and
                all(web[k] == v for k, v in self.plugin['coreRelease'].items()), 'Выбран другой Web Core')
        return dict(core=web['version'], designSystemId=self.system_id)

    def readback(self):
        exported = self.api('POST', self.ds + '/component-config/export?version=draft', {'platform': 'web'})
        verify_export(self.data, exported['components'])
        catalog = {item['id']: item['name'] for item in self.api('GET', self.ds + '/components?version=draft')
                   if item['platform'] == 'web'}
        links = {(catalog.get(edge['parentId']), catalog.get(edge['childId']), edge['type'])
                 for edge in self.api('GET', self.ds + '/component-deps?version=draft')}
        for edge in self.data['dependencies']:
            require((edge['parent'], edge['child'], edge['type']) in links, f'Отсутствует связь {edge}')
        self.fetch()
        meta = json.loads((self.snapshot / '.sdds/components/meta.json').read_bytes())
        verify_export(self.data, meta['components'])
        verify_links(self.data, self.snapshot / '.sdds/components', meta['components'])
        return dict(components=self.names, configurations=len(meta['components']))

    def generate(self):
        generator = ROOT / 'js/cli/bin/dsbuilder-web-generator.js'
        with tempfile.TemporaryDirectory(prefix='web-seed-') as directory:
            out = Path(directory)
            self.command('generate', ['node', generator, 'ds', '--package', '--name', 'seed-check',
                                      '--sdds', self.snapshot / '.sdds', '--out', out,
                                      '--core-version', self.plugin['coreRelease']['version']])
            self.command('install', ['npm', 'install', '--prefer-offline', '--no-audit', '--no-fund'], out)
            self.command('build', ['npm', 'run', 'build'], out)
            manifests = self.directory / 'manifests.json'
            self.command('manifests', ['node', generator, 'manifests', '--out', manifests])
            verify_library(self.data, out, json.loads(manifests.read_bytes()))
            return dict(components=self.names)

    def preview_check(self):
        self.browser()
        results = json.loads((self.directory / 'browser-results.json').read_bytes())
        passed = sorted(row['component'] for row in results if row['response']['type'] == 'success')
        require(passed == self.names, f'Пропущены компоненты {sorted(set(self.names) - set(passed))}')
        console = json.loads((self.directory / 'browser-console.json').read_bytes())
        errors = [entry for entry in console if entry['type'] in ('crash', 'error')]
        require(not errors, f'Диагностика браузера: {errors[:3]}')
        warnings = [entry for entry in console if entry['type'] == 'warning']
        return dict(components=passed, consoleWarnings=warnings)


def execute(run):
    stages = [('files', run.files), ('infrastructure', run.start), ('publication', run.publish),
              ('readback', run.readback), ('generation', run.generate), ('browser', run.preview_check)]
    try:
        for name, operation in stages:
            try:
                run.stage(name, operation)
            except Exception as error:
                print(f'[web-seed] {name}: {error}', flush=True)
                if name != 'generation':
                    break
    finally:
        done = {item['name'] for item in run.report['stages']}
        for name, _ in stages:
            if name not in done:
                run.report['stages'].append(dict(name=name, status='not-run'))
        run.stage('cleanup', run.cleanup)
        if all(item['status'] == 'passed' for item in run.report['stages']):
            run.report['status'] = 'passed'
        write_report(run.report, run.directory)
    return 0 if run.report['status'] == 'passed' else 1


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--full', action='store_true', required=True)
    parser.add_argument('--report-dir', type=Path, default=ROOT / '.agent-workflow/validate-web-seed/reports' / uuid.uuid4().hex)
    raise SystemExit(execute(WebRun(parser.parse_args().report_dir)))
