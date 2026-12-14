#!/usr/bin/env python3
"""Bind every verifier cell to the exact ZIP that the release will publish."""
import argparse
import hashlib
import json
import subprocess
from pathlib import Path


def digest(path):
    value = hashlib.sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            value.update(chunk)
    return value.hexdigest()


def archive(directory):
    files = list(directory.glob('*.zip'))
    if len(files) != 1:
        raise ValueError(f'Expected exactly one plugin ZIP in {directory}, got {len(files)}')
    return files[0]


def check(directory, source_sha):
    manifest = json.loads((directory / 'verification-manifest.json').read_text())
    plugin = archive(directory)
    if manifest != {'source_sha': source_sha, 'file': plugin.name, 'sha256': digest(plugin)}:
        raise ValueError('Plugin artifact or source SHA differs from the verification manifest')
    return plugin.resolve()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=['record', 'check'])
    parser.add_argument('--directory', type=Path, required=True)
    parser.add_argument('--source-sha', required=True)
    args = parser.parse_args()
    if args.mode == 'record':
        root = Path(__file__).resolve().parents[2]
        actual_sha = subprocess.check_output(['git', '-C', str(root), 'rev-parse', 'HEAD'], text=True).strip()
        if actual_sha != args.source_sha:
            raise SystemExit('Checked-out commit differs from the requested artifact source SHA')
        plugin = archive(args.directory)
        (args.directory / 'verification-manifest.json').write_text(json.dumps({
            'source_sha': args.source_sha, 'file': plugin.name, 'sha256': digest(plugin),
        }, indent=2) + '\n')
    else:
        print(check(args.directory, args.source_sha))
