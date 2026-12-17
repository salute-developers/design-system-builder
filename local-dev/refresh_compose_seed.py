#!/usr/bin/env python3
"""Готовит проверенный набор ресурсов и заменяет его с откатом при ошибке."""
import argparse
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile

from compose_seed import apply_adaptation, archive_files, digest, encode, require
from validate_compose_seed import MANIFEST, ROOT, check, fetch, load, properties


def replace_resources(root, staged, paths, copy=shutil.copy2):
    # Проверка завершена до записи; резервные копии позволяют откатить любой сбой замены.
    with tempfile.TemporaryDirectory(prefix='.seed-backup-', dir=root) as directory:
        backup = Path(directory)
        changed = []
        try:
            for relative in paths:
                current, candidate = root / relative, staged / relative
                target = backup / relative
                target.parent.mkdir(parents=True, exist_ok=True)
                if current.exists():
                    shutil.copy2(current, target)
                changed.append((relative, current.exists()))
                current.parent.mkdir(parents=True, exist_ok=True)
                copy(candidate, current)
        except BaseException:
            for relative, existed in reversed(changed):
                if existed:
                    shutil.copy2(backup / relative, root / relative)
                else:
                    (root / relative).unlink(missing_ok=True)
            raise


def provenance(manifest):
    core, sources = manifest['core'], manifest['sources']
    return '\n'.join([
        '<!-- provenance:start -->',
        f"- Compose Core: `{core['libraryId']}/{core['platform']}` `{core['version']}`, api-meta SHA-256 `{core['apiMetaSha256']}`.",
        f"- Compose plugin: build `{manifest['preview']['build']}`, SHA-256 `{manifest['preview']['sha256']}`.",
        *[f"- {kind}: `{sources[kind]['name']}` `{sources[kind]['version']}`, source `{sources[kind]['commit']}`, archive SHA-256 `{sources[kind]['sha256']}`." for kind in ('theme', 'components')],
        f"- Adaptation: `{manifest['adaptation']['path']}`, SHA-256 `{manifest['adaptation']['sha256']}`.",
        '<!-- provenance:end -->'])


def verify_working_files(root, manifest):
    from validate_compose_seed import verify_file
    actual = {str(p.relative_to(root)) for kind in ('theme', 'components')
              for p in (root / 'local-dev/design-system' / kind).rglob('*.json')}
    expected = set(manifest['files'])
    require(actual == expected,
            'Изменён состав рабочих файлов: ' + ', '.join(sorted(actual ^ expected)))
    for relative, expected_hash in manifest['files'].items():
        verify_file(root, relative, expected_hash)


def refresh(root, android, plugin, source_commit, read=fetch):
    manifest = load(root, MANIFEST)
    verify_working_files(root, manifest)
    android_commit = subprocess.check_output(['git', '-C', str(android), 'rev-parse', 'HEAD'], text=True).strip()
    module = manifest['sources']['android']['module']
    # Читаем именно Git-объект, а не изменённый локальный gradle.properties.
    props = properties(subprocess.check_output(['git', '-C', str(android), 'show',
                                               android_commit + ':' + module + '/gradle.properties'], text=True))
    require(len(source_commit) == 40 and all(c in '0123456789abcdef' for c in source_commit),
            'Нужен точный коммит theme-converter')
    # Манифест целевого Core и операции пересматриваются явно перед обновлением.
    with tempfile.TemporaryDirectory(prefix='.seed-candidate-', dir=root) as directory:
        staged = Path(directory)
        for path in ('local-dev/design-system', 'local-dev/compose-preview'):
            shutil.copytree(root / path, staged / path)
        (staged / 'local-dev/README.md').write_bytes((root / 'local-dev/README.md').read_bytes())
        staged_manifest = json.loads(json.dumps(manifest))
        for kind, prefix in (('theme', 'themes'), ('components', 'components')):
            name, version = props[kind + '-name'], props[kind + '-version']
            relative = f'{prefix}/{name}/{version}.zip'
            raw = read(f'https://raw.githubusercontent.com/salute-developers/theme-converter/{source_commit}/{relative}')
            source = staged_manifest['sources'][kind]
            source.update(name=name, version=version, commit=source_commit, path=relative, sha256=digest(raw))
            (staged / source['archive']).write_bytes(raw)
            files = archive_files(raw, kind)
            if kind == 'components':
                files = apply_adaptation(files, load(root, manifest['adaptation']['path']))
            target = staged / 'local-dev/design-system' / kind
            shutil.rmtree(target)
            for name, value in files.items():
                path = target / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(value)
        staged_manifest['sources']['android']['commit'] = android_commit
        shutil.copy2(plugin, staged / manifest['preview']['path'])
        # Смена координат Core без явного пересмотра адаптации не разрешается.
        staged_manifest['preview']['sha256'] = digest(plugin.read_bytes())
        import zipfile
        with zipfile.ZipFile(plugin) as archive:
            pm = json.loads(archive.read('preview-plugin.json'))
        staged_manifest['preview'].update(build=pm['version'], sourceCommit=pm['commit'],
                                           provenance='Архив из указанной рабочей копии plasma-android; хеш закреплён.')
        staged_manifest['files'] = {str(p.relative_to(staged)): digest(p.read_bytes())
                                   for kind in ('theme', 'components')
                                   for p in sorted((staged / 'local-dev/design-system' / kind).rglob('*.json'))}
        (staged / MANIFEST).write_bytes(encode(staged_manifest))
        from update_backend_compose_seed import update, BACKEND_SEED, CORE_FIXTURE
        update(staged)
        staged_manifest = load(staged, MANIFEST)
        check(staged, token_root=root)
        readme = (staged / 'local-dev/README.md').read_text()
        require(len(re.findall(r'<!-- provenance:start -->.*?<!-- provenance:end -->', readme, re.S)) == 1,
                'Неоднозначный блок происхождения README')
        (staged / 'local-dev/README.md').write_text(re.sub(
            r'<!-- provenance:start -->.*?<!-- provenance:end -->',
            lambda _: provenance(staged_manifest), readme, flags=re.S))
        paths = sorted(set(manifest['files']) | set(staged_manifest['files']))
        require(set(manifest['files']) == set(staged_manifest['files']),
                'Смена состава файлов требует явного обновления манифеста перед refresh')
        paths += [s['archive'] for k, s in staged_manifest['sources'].items() if k != 'android']
        paths += [manifest['preview']['path'], MANIFEST, 'local-dev/README.md', BACKEND_SEED, CORE_FIXTURE]
        verify_working_files(root, manifest)
        replace_resources(root, staged, paths)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--plasma-android', required=True, type=Path)
    parser.add_argument('--plugin', required=True, type=Path)
    parser.add_argument('--source-commit', required=True)
    args = parser.parse_args()
    refresh(ROOT, args.plasma_android.resolve(), args.plugin.resolve(), args.source_commit)


if __name__ == '__main__':
    main()
