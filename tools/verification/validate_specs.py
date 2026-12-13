"""Validate changed active Changes and published specs, without product builds."""
import json
import os
import subprocess
from pathlib import Path
from graph import ROOT

plan = json.loads(Path(os.environ['DSBUILDER_VERIFICATION_PLAN']).read_text())
changes = set()
specs = False
for path in plan['paths']:
    parts = path.split('/')
    if path.startswith('openspec/changes/') and len(parts) > 3 and parts[2] != 'archive':
        if (ROOT / 'openspec/changes' / parts[2]).is_dir():
            changes.add(parts[2])
    elif path.startswith(('openspec/specs/', 'openspec/changes/archive/')):
        specs = True
for change in sorted(changes):
    subprocess.run(['openspec', 'validate', change, '--type', 'change', '--strict', '--no-interactive'], check=True)
if specs:
    subprocess.run(['openspec', 'validate', '--specs', '--strict', '--no-interactive'], check=True)
