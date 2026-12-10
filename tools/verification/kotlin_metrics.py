#!/usr/bin/env python3
"""Run unchanged Strictacode on exactly its Kotlin input files, without build trees.

Strictacode 0.0.12's generic ignore discovery recursively traverses generated
native/Node output even though its Kotlin collector already excludes it. The
projection retains source paths, configs and .gitignore; metrics and thresholds
are still calculated and compared by the repository's existing tool.
"""
import argparse
import os
import json
import shlex
from pathlib import Path
import shutil
import subprocess
import tempfile
from graph import ROOT

# Exact Kotlin collector defaults in the pinned Strictacode 0.0.12.
IGNORED = {'build', '.gradle', '.idea', '.git', 'target', 'out'}


def project_sources(source, target):
    count = 0
    for directory, directories, files in os.walk(source):
        directories[:] = [name for name in directories if name not in IGNORED]
        for name in files:
            if not (name.endswith('.kt') or name == '.gitignore' or name.startswith('.strictacode.')):
                continue
            original = Path(directory) / name
            destination = target / original.relative_to(source)
            destination.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(original, destination)
            count += name.endswith('.kt')
    return count


def validate_collector():
    executable = shutil.which('strictacode')
    if not executable:
        raise RuntimeError('Install the pinned Strictacode before verification')
    with Path(executable).open(errors='replace') as stream:
        shebang = stream.readline().strip()
    if not shebang.startswith('#!'):
        raise RuntimeError('Cannot identify the Python interpreter of Strictacode')
    command = [*shlex.split(shebang[2:]), '-c',
               'import json,importlib.metadata; from strictacode.kotlin.constants import IGNORED_DIRS; '
               'print(json.dumps({"version":importlib.metadata.version("strictacode"),"ignored":sorted(IGNORED_DIRS)}))']
    policy = json.loads(subprocess.check_output(command, text=True))
    if policy['version'] != '0.0.12' or set(policy['ignored']) != IGNORED:
        raise RuntimeError('Revalidate source projection for the installed Strictacode Kotlin collector')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('contour', choices=['backend', 'frontend'])
    args = parser.parse_args()
    if 'strictacode==0.0.12' not in (ROOT / 'tools/strictacode-requirements.txt').read_text():
        raise SystemExit('Revalidate the Kotlin source projection for the new Strictacode version')
    validate_collector()
    source = ROOT / (args.contour + '-kt')
    with tempfile.TemporaryDirectory(prefix='dsbuilder-kotlin-metrics-') as tmp:
        target = Path(tmp) / source.name
        target.mkdir()
        count = project_sources(source, target)
        print(f'Strictacode: preserving {count} Kotlin files and relative paths; build outputs are not copied', flush=True)
        subprocess.run([str(ROOT/'tools/strictacode'), 'compare', args.contour, str(target)], cwd=ROOT, check=True)
