#!/usr/bin/env python3
"""Validate the task-owned IDE cache before Gradle consumes restored files."""
import argparse
import json
from pathlib import Path
import shutil
from resources import write_profile
from ide_archive import digest

MARKER = 'verification-cache-manifest.json'


def contents(root):
    result = {}
    for path in sorted((root / 'ides').rglob('*')):
        key = path.relative_to(root).as_posix()
        if path.is_symlink():
            target = __import__('os').readlink(path)
            if not path.resolve().is_relative_to((root / 'ides').resolve()):
                raise ValueError(f'External symlink in IDE cache: {key}')
            result[key] = 'symlink:' + target
            continue
        if path.is_dir():
            continue
        result[key] = digest(path)
    return result


def configure(root, gradle_home):
    # Dotted ORG_GRADLE_PROJECT names do not survive every wrapper shell (Linux sh).
    write_profile(gradle_home, {
        'org.jetbrains.intellij.platform.intellijPlatformCache': str(root.resolve() / 'metadata'),
        'org.jetbrains.intellij.platform.intellijPlatformIdesCache': str(root.resolve() / 'ides'),
        'org.jetbrains.intellij.platform.intellijPlatformIdesCacheEnabled': 'true',
    })


def record(root):
    if not root.is_dir():
        raise ValueError('IDE cache was not created: ' + str(root))
    entries = contents(root)
    if not entries:
        raise ValueError('IDE cache is empty: ' + str(root))
    if not any(key.endswith('/product-info.json') for key in entries) or not any(key.endswith('.jar') for key in entries):
        raise ValueError('IDE cache does not contain an extracted SDK: ' + str(root))
    (root / MARKER).write_text(json.dumps(entries, sort_keys=True) + '\n')


def valid(root):
    try:
        expected = json.loads((root / MARKER).read_text())
        return bool(expected) and expected == contents(root)
    except (OSError, ValueError):
        return False


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=['record', 'restore', 'configure'])
    parser.add_argument('directory', type=Path)
    args = parser.parse_args()
    if args.mode == 'configure':
        home = __import__('os').environ.get('GRADLE_USER_HOME')
        if not home:
            raise SystemExit('Set GRADLE_USER_HOME explicitly before configuring the IDE cache')
        configure(args.directory, Path(home))
    elif args.mode == 'restore':
        if args.directory.exists() and not valid(args.directory):
            # Only the dedicated runner-temporary directory is eligible for repair.
            runner_temp = Path(__import__('os').environ['RUNNER_TEMP']).resolve()
            if args.directory.resolve().parent != runner_temp or args.directory.name != 'ide-platform':
                raise SystemExit('Refusing to repair a directory outside the dedicated runner cache')
            shutil.rmtree(args.directory)
            print('Invalid cache removed; Gradle must obtain verified dependencies again')
    else:
        record(args.directory)
