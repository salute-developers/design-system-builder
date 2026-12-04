#!/usr/bin/env python3
"""Подготавливает ресурс backend штатным Kotlin-кодеком без сети к источникам сида."""
import argparse
import json
from pathlib import Path
import subprocess

from compose_seed import digest

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = 'local-dev/design-system/compose-seed-manifest.json'
BACKEND_SEED = 'backend-kt/ds-service/feature-components/src/main/resources/compose-component-seeds.json'
CORE_FIXTURE = 'backend-kt/ds-service/runtime/src/test/resources/compose-seed/core-import.json'


def update(root):
    subprocess.run(['./gradlew', ':feature-components:generateComposeSeed', '-PcomposeSeedRoot=' + str(root.resolve())],
                   cwd=ROOT / 'frontend-kt', check=True)
    manifest = json.loads((root / MANIFEST).read_text())
    manifest['backendSeed'] = dict(path=BACKEND_SEED, sha256=digest((root / BACKEND_SEED).read_bytes()))
    (root / MANIFEST).write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + '\n')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=ROOT)
    update(parser.parse_args().root)
