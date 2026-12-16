#!/usr/bin/env python3
"""Execute a planned task list as argv (never interpolate paths into shell code)."""
import argparse
import json
import os
import re
import subprocess
from pathlib import Path
from graph import ROOT
from plan import CLI_DEBUG_EXECUTABLE_TASKS


def execute(plan, contour, mode, dry_run=False, shard=None, split_runtime=False):
    if split_runtime and (contour != 'backend-kt' or mode != 'ci'):
        raise ValueError('Runtime splitting applies only to backend CI')
    if contour in ('backend-kt', 'frontend-kt'):
        if mode == 'compile' and contour in plan.get('unverified', []):
            raise ValueError('Gradle model inputs changed; run tools/verification/refresh-graph before CodeQL')
        tasks = plan['codeql'][contour] if mode == 'compile' else plan['tasks'][contour][mode]
        if shard is not None:
            if contour != 'frontend-kt' or mode != 'ci':
                raise ValueError('Shards apply only to frontend CI')
            tasks = plan['frontend_shards'].get(shard)
            if not tasks:
                raise ValueError('Missing or empty selected frontend shard: ' + shard)
        if not tasks:
            return
        if not all(re.fullmatch(r':[\w:-]+', task) for task in tasks):
            raise ValueError('Invalid Gradle task in verification plan')
        command = ['./gradlew', *tasks, '--stacktrace']
        if contour == 'backend-kt' and mode == 'ci':
            command.extend(['--init-script', 'ci/test-logging.init.gradle', '--continue'])
            if split_runtime and plan['jobs'].get('backend_runtime'):
                command.extend(['--exclude-task', ':ds-service:runtime:integrationTest'])
        if contour == 'frontend-kt':
            needs_jcef = mode != 'compile' and plan['jobs']['ide'] and shard in (None, 'ide', 'fallback')
            command.append('-PidePluginUseJcefRuntime=' + str(needs_jcef).lower())
            if mode == 'ci' and shard in ('native-macos-x64', 'fallback'):
                command.extend(['--init-script', 'ci/rosetta-x64-tests.init.gradle'])
        if contour == 'frontend-kt' and mode == 'ci' and ':verifyFull' in tasks:
            for task in sorted(CLI_DEBUG_EXECUTABLE_TASKS):
                command.extend(['--exclude-task', task])
        if mode == 'compile':
            command.extend(['--rerun-tasks', '--no-build-cache'])
        if dry_run:
            command.append('--dry-run')
        print(f'{contour}: {" ".join(command)}', flush=True)
        subprocess.run(command, cwd=ROOT / contour, check=True)
        return
    scripts = {
        'js/apps/client': ['build'] if mode == 'fast' else ['test:e2e:check', 'test', 'build'],
        'js/cli': ['typecheck', 'test'],
        'js/apps/figma-plugin': ['core:build', 'test', 'build:pixso'],
    }
    for package in plan['packages']:
        for script in scripts[package]:
            command = ['npm', 'run', script]
            print(f'{package}: {" ".join(command)}', flush=True)
            if not dry_run:
                subprocess.run(command, cwd=ROOT / package, check=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--plan', default=os.environ.get('DSBUILDER_VERIFICATION_PLAN'))
    parser.add_argument('--contour', required=True, choices=['backend-kt', 'frontend-kt', 'js'])
    parser.add_argument('--mode', choices=['fast', 'ci', 'compile'], default='fast')
    parser.add_argument('--dry-run', action='store_true')
    parser.add_argument('--shard')
    parser.add_argument('--split-runtime', action='store_true')
    args = parser.parse_args()
    if not args.plan:
        parser.error('Pass --plan or DSBUILDER_VERIFICATION_PLAN with the complete plan file path')
    plan = json.loads(Path(args.plan).read_text())
    execute(plan, args.contour, args.mode, args.dry_run, args.shard, args.split_runtime)
