#!/usr/bin/env python3
"""Bound disposable Gradle task outputs before setup-gradle saves its cache."""
import argparse
import json
import os
from pathlib import Path
import re


def trim(directory, limit):
    # Only complete content-addressed entries; never touch locks or Gradle's
    # journals. Removing a task result causes recomputation, not skipped work.
    entries = sorted((p for p in directory.iterdir() if p.is_file() and
                      re.fullmatch(r'[0-9a-f]{32}', p.name)), key=lambda p: p.stat().st_mtime) if directory.exists() else []
    total = before = sum(p.stat().st_size for p in entries)
    removed = 0
    for entry in entries:
        if total <= limit:
            break
        size = entry.stat().st_size
        entry.unlink()
        total -= size
        removed += 1
    return {'before_bytes': before, 'after_bytes': total, 'removed_entries': removed, 'limit_bytes': limit}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--max-mib', type=int, required=True)
    args = parser.parse_args()
    if args.max_mib < 1:
        parser.error('--max-mib must be positive')
    home = Path(os.environ.get('GRADLE_USER_HOME', str(Path.home()/'.gradle')))
    print(json.dumps(trim(home/'caches/build-cache-1', args.max_mib * 1024**2), indent=2))
