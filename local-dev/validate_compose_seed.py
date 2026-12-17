#!/usr/bin/env python3
"""Проверяет целостность, адаптацию, покрытие и новые версии Compose-сида."""
import argparse
import json
from pathlib import Path
import subprocess
import sys
import urllib.error
import urllib.request
import zipfile

from compose_seed import (SeedError, apply_adaptation, archive_files, canonical, coverage,
                          digest, preview_matrix, require, safe_path, expand_theme_exceptions, config_strings)

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = 'local-dev/design-system/compose-seed-manifest.json'


def load(root, relative):
    return json.loads(safe_path(root, relative).read_bytes())


def verify_file(root, relative, expected):
    path = safe_path(root, relative)
    actual = digest(path.read_bytes())
    require(actual == expected, f'{relative}: SHA-256 ожидался {expected}, получен {actual}')
    return path


def properties(text):
    return dict(line.split('=', 1) for raw in text.splitlines()
                if (line := raw.strip()) and not line.startswith('#') and '=' in line)


def fetch(url):
    try:
        with urllib.request.urlopen(url, timeout=60) as response:
            return response.read()
    except (OSError, urllib.error.URLError) as error:
        raise SeedError(f'Источник недоступен: {url}: {type(error).__name__}') from error


def check_upstream(manifest, read=fetch, resolve=None):
    upstream = manifest['upstream']
    repository = upstream['repository']
    require(repository == 'salute-developers/plasma-android', 'Неизвестный репозиторий наблюдения')
    branch = upstream['branch']
    require(branch and not branch.startswith('-') and not any(c.isspace() for c in branch), 'Некорректная ветка')
    if resolve is None:
        def resolve():
            output = subprocess.run(['git', 'ls-remote', '--exit-code',
                                     'https://github.com/' + repository + '.git', 'refs/heads/' + branch],
                                    check=True, capture_output=True, text=True, timeout=60).stdout
            return output.split()[0]
    try:
        commit = resolve()
    except (subprocess.SubprocessError, OSError, IndexError) as error:
        raise SeedError(f'Источник недоступен: {repository}/{branch}') from error
    require(len(commit) == 40 and all(c in '0123456789abcdef' for c in commit), 'Нет точного коммита источника')
    base = f'https://raw.githubusercontent.com/{repository}/{commit}/'
    module = properties(read(base + upstream['module'] + '/gradle.properties').decode())
    core = properties(read(base + upstream['coreProperties']).decode())
    found = dict(theme=module['theme-version'], components=module['components-version'],
                 core='.'.join(core['version' + v] for v in ('Major', 'Minor', 'Patch')))
    pinned = {k: manifest['sources'][k]['version'] for k in ('theme', 'components')}
    pinned['core'] = manifest['core']['version']
    # gradle.properties объявляет версию библиотеки, а суффикс манифеста идентифицирует сборку.
    pinned['core'] = pinned['core'].removesuffix('-dev.' + manifest['sources']['android']['commit'])
    return dict(commit=commit, pinned=pinned, found=found, changed=found != pinned)


def check(root, *, token_root=None):
    manifest = load(root, MANIFEST)
    require(manifest['schemaVersion'] == 1, 'Неподдерживаемая версия манифеста')
    sources = manifest['sources']
    adaptation = manifest['adaptation']
    verify_file(root, adaptation['path'], adaptation['sha256'])
    operations = load(root, adaptation['path'])
    require('coreRelease' not in operations and 'metaSha256' not in operations,
            'Файл правок дублирует целевой Core')
    require(operations['validatedCoreApiMetaSha256'] == manifest['core']['apiMetaSha256'],
            'Адаптация требует повторной проверки для этого Core')
    require(operations['manifest'] == Path(MANIFEST).name, 'Некорректная ссылка на манифест')
    trees = {}
    for kind in ('components', 'theme'):
        source = sources[kind]
        require(len(source['commit']) == 40 and all(c in '0123456789abcdef' for c in source['commit'])
                and source['version'], f'Незакреплённый источник {kind}')
        require(source['repository'] == 'salute-developers/theme-converter', f'Другой источник {kind}')
        prefix = 'components' if kind == 'components' else 'themes'
        require(source['path'] == f'{prefix}/{source["name"]}/{source["version"]}.zip',
                f'Путь архива не соответствует версии {kind}')
        path = verify_file(root, source['archive'], source['sha256'])
        trees[kind] = archive_files(path.read_bytes(), kind)
    adapted = apply_adaptation(trees['components'], operations)
    expected_paths = {'local-dev/design-system/components/' + name: raw for name, raw in adapted.items()}
    expected_paths.update({'local-dev/design-system/theme/' + name: raw for name, raw in trees['theme'].items()})
    actual_paths = {str(p.relative_to(root)) for sub in ('components', 'theme')
                    for p in (root / 'local-dev/design-system' / sub).rglob('*') if p.is_file()}
    require(actual_paths == set(expected_paths) == set(manifest['files']),
            f'Состав файлов изменился: {sorted(actual_paths ^ set(expected_paths))}')
    for relative, expected in manifest['files'].items():
        path = verify_file(root, relative, expected)
        # Формат JSON темы может отличаться, но его байтовый хеш закреплён выше.
        require(json.loads(path.read_bytes()) == json.loads(expected_paths[relative]),
                f'Необъяснённое отличие от исходника и правок: {relative}')
    exception_file = manifest['themeExceptions']
    verify_file(root, exception_file['path'], exception_file['sha256'])
    exceptions = expand_theme_exceptions(load(root, exception_file['path']))
    gradients = json.loads(trees['theme']['android/android_gradient.json'])
    references = config_strings(root / 'local-dev/design-system/components')
    for (_, name, mode), group in exceptions.items():
        require(gradients.get(mode + '.' + name) == group['expectedValue'],
                f'Изменилось исходное значение исключения темы: {mode}.{name}')
        require(name not in references, f'Исключённый токен используется компонентом: {name}')
    preview = manifest['preview']
    path = verify_file(root, preview['path'], preview['sha256'])
    with zipfile.ZipFile(path) as archive:
        plugin = json.loads(archive.read('preview-plugin.json'))
        raw_meta = archive.read('api-meta.json')
        metadata = json.loads(raw_meta)
    require(plugin['coreRelease'] == {k: manifest['core'][k] for k in ('libraryId', 'platform', 'version')},
            'Координаты Core плагина отличаются от манифеста')
    require(manifest['core']['platform'] == 'compose', 'Нужен Compose Core')
    require(plugin['uikitComposeVersion'] == manifest['core']['version'], 'Версия библиотеки отличается')
    require(plugin['version'] == preview['build'], 'Другая сборка плагина')
    require(plugin['commit'] == preview['sourceCommit'], 'Другое происхождение плагина')
    require(digest(raw_meta) == plugin['apiMetaSha256'] == manifest['core']['apiMetaSha256'],
            'Хеш api-meta.json не соответствует Core')
    package = load(root, 'local-dev/design-system/components/meta.json')
    require(package['name'] == sources['components']['name'], 'Имя пакета не соответствует исходнику')
    result = coverage(metadata, package, manifest['coverageExceptions'])
    from update_backend_compose_seed import BACKEND_SEED
    backend = manifest['backendSeed']
    require(backend['path'] == BACKEND_SEED, 'Неверный путь backend-сида')
    verify_file(root, backend['path'], backend['sha256'])
    generated = load(root, backend['path'])
    require(generated['core'] == manifest['core'], 'Core backend-сида отличается')
    prefix = 'local-dev/design-system/components/'
    require(generated['sources'] == {name.removeprefix(prefix): value
            for name, value in manifest['files'].items() if name.startswith(prefix)},
            'Backend-сид устарел: выполните python3 local-dev/update_backend_compose_seed.py')
    require([(e['componentName'], e['styleName']) for e in generated['components']] ==
            [(e['componentName'], e['styleName']) for e in package['components']], 'Состав backend-сида отличается')
    from seed_checks import verify_compose
    verify_compose(token_root or root, generated["components"], metadata)
    matrix = []
    for entry in package['components']:
        path = safe_path(root / 'local-dev/design-system/components', entry['config'])
        require(str(path.relative_to(root.resolve())) in expected_paths, f'Неизвестный файл {entry["config"]}')
        config = json.loads(path.read_bytes())
        matrix.append(dict(component=entry['componentName'], style=entry['styleName'],
                           combinations=preview_matrix(config)))
    return dict(core=manifest['core'], preview=preview, sources=sources, coverage=result,
                themeExceptionCount=len(exceptions), matrix=matrix, combinationCount=sum(len(x['combinations']) for x in matrix))


def write_report(report, directory):
    directory.mkdir(parents=True, exist_ok=True)
    (directory / 'report.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n')
    lines = ['# Проверка ' + report.get('platform', 'compose') + '-сида', report.get('sha', ''), '', 'Результат: ' + report['status'], '']
    if report.get('error'):
        lines += [report['error'], '']
    for stage in report['stages']:
        lines += ['## ' + stage['name'], '', stage['status'], '']
        if 'seconds' in stage:
            lines += [f"Длительность: {stage['seconds']} с", '']
        if report.get('platform') == 'web' and 'data' in stage:
            details = stage['data']
            if 'plugin' in details:
                lines += [f"Web Core: {details['core']['version']}, плагин: {details['plugin']}", '']
            if 'components' in details:
                lines += [f"Компонентов: {len(details['components'])}", '']
        if 'error' in stage:
            lines += [stage['error'], '']
    if data := report.get('data'):
        lines += [f"Core: `{data['core']['version']}`; конфигураций: {data['coverage']['configurationCount']}; "
                  f"сочетаний: {data['combinationCount']}.", '', 'Подробности и матрица: `report.json`.', '']
        for kind in ('theme', 'components'):
            source = data['sources'][kind]
            lines += [f"- {kind}: `{source['name']}` `{source['version']}`, `{source['commit']}`, SHA-256 `{source['sha256']}`."]
        lines += ['', '## Покрытие', '', ', '.join(data['coverage']['covered']), '', '## Исключения', '']
        lines += [f"- {entry['component']}: {entry['reason']}" for entry in data['coverage']['excluded']]
    if report.get('upstream'):
        lines += ['', '## Версии источника', '', '```json',
                  json.dumps(report['upstream'], ensure_ascii=False, indent=2), '```']
    (directory / 'report.md').write_text('\n'.join(lines) + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=ROOT)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--check', action='store_true')
    mode.add_argument('--check-upstream', action='store_true')
    parser.add_argument('--report-dir', type=Path)
    args = parser.parse_args()
    if args.report_dir is None:
        args.report_dir = ROOT / '.agent-workflow/validate-compose-seed/reports' / ('upstream' if args.check_upstream else 'files')
    report = dict(status='failed', stages=[])
    stage = dict(name='upstream' if args.check_upstream else 'files', status='failed')
    report['stages'].append(stage)
    try:
        if args.check_upstream:
            result = check_upstream(load(args.root, MANIFEST))
            report['upstream'] = result
            require(not result['changed'], f'Найдены новые версии: {result}')
        else:
            report['data'] = check(args.root.resolve())
        stage['status'] = report['status'] = 'passed'
    except (SeedError, OSError, KeyError, TypeError, ValueError, zipfile.BadZipFile) as error:
        stage['error'] = str(error)
    write_report(report, args.report_dir)
    print(json.dumps({k: v for k, v in report.items() if k != 'data'}, ensure_ascii=False))
    return 0 if report['status'] == 'passed' else 1


if __name__ == '__main__':
    sys.exit(main())
