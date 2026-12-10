#!/usr/bin/env python3
"""Validate the task-owned IDE cache before Gradle consumes restored files."""
import argparse
import json
from pathlib import Path
import shutil
from ide_archive import digest

MARKER = 'verification-cache-manifest.json'


def contents(root):
    result = {}
    for path in sorted(root.rglob('*')):
        if path == root / MARKER:
            continue
        key = path.relative_to(root).as_posix()
        if path.is_symlink():
            target = __import__('os').readlink(path)
            if not path.resolve().is_relative_to(root.resolve()):
                raise ValueError(f'External symlink in IDE cache: {key}')
            result[key] = 'symlink:' + target
            continue
        if path.is_dir():
            continue
        result[key] = digest(path)
    return result


def valid(root):
    try:
        expected = json.loads((root / MARKER).read_text())
        return expected == contents(root)
    except (OSError, ValueError):
        return False


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=['record', 'restore'])
    parser.add_argument('directory', type=Path)
    args = parser.parse_args()
    if args.mode == 'restore':
        if args.directory.exists() and not valid(args.directory):
            # Only the dedicated runner-temporary directory is eligible for repair.
            runner_temp = Path(__import__('os').environ['RUNNER_TEMP']).resolve()
            if args.directory.resolve().parent != runner_temp or args.directory.name != 'ide-platform':
                raise SystemExit('Refusing to repair a directory outside the dedicated runner cache')
            shutil.rmtree(args.directory)
            print('Invalid cache removed; Gradle must obtain verified dependencies again')
    elif args.directory.exists():
        (args.directory / MARKER).write_text(json.dumps(contents(args.directory), sort_keys=True) + '\n')
