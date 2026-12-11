#!/usr/bin/env python3
"""Compare sharded frontend dry-run graphs against the previous build/check roots.

Explicit infrastructure acceptance; does not execute tests or prove performance.
"""
import argparse
import json
from pathlib import Path
import re
import subprocess

from graph import ROOT, SNAPSHOT
from plan import task_path

# These lifecycle/report wrappers may disappear; their executable prerequisites may not.
AGGREGATES = {'build', 'assemble', 'check', 'allTests', 'jsTest', 'compileSharedMcpDependencyGraph'}


def compare(plan, snapshot, output):
    if plan.get('deferred_frontend_shards'):
        raise ValueError('Use a full --all plan; ordinary PRs intentionally defer Native checks')
    if 'frontend-kt' in plan.get('unverified', []):
        raise ValueError('Refresh the Gradle graph before comparing shards')
    output.mkdir(parents=True, exist_ok=True)
    legacy = {':architecture-tests:test'}
    for key in plan['selected']:
        node = snapshot['nodes'][key]
        if node['build'] != 'frontend-kt':
            continue
        wanted = {'build', 'detekt', 'spotlessCheck', 'buildPlugin', 'releaseToolsTest',
                  'npmPackCliNodeSmoke', 'linkReleaseExecutableMingwX64'} | set(node['unit_tasks'])
        legacy.update(task_path(node, name) for name in wanted.intersection(node['tasks']))

    def dry_run(name, tasks, jcef):
        log = output / (name + '.log')
        with log.open('w') as stream:
            subprocess.run(['./gradlew', *sorted(tasks), '--dry-run',
                            '-PidePluginUseJcefRuntime=' + str(jcef).lower()],
                           cwd=ROOT / 'frontend-kt', stdout=stream, stderr=subprocess.STDOUT, check=True)
        return set(re.findall(r'^(:\S+) SKIPPED$', log.read_text(), re.M))

    expected = dry_run('legacy', legacy, plan['jobs']['ide'])
    graphs = {shard: dry_run(shard, tasks, shard == 'ide')
              for shard, tasks in sorted(plan['frontend_shards'].items())}
    actual = set().union(*graphs.values())
    omitted = sorted(expected - actual)
    missing = [task for task in omitted if task.rsplit(':', 1)[-1] not in AGGREGATES]
    extra = sorted(actual - expected)
    # Detect accidental umbrella dependencies crossing shard boundaries.
    isolation_errors = []
    for shard, tasks in graphs.items():
        for task in tasks:
            if 'android-studio' in task and shard != 'ide':
                isolation_errors.append(f'{shard}: unexpected IDE task {task}')
            if re.search(r':link(?:Debug|Release)', task) and not shard.startswith('native-'):
                isolation_errors.append(f'{shard}: unexpected Native link {task}')
            if ':linkReleaseExecutable' in task:
                platform = {'native-macos-arm64': 'MacosArm64', 'native-macos-x64': 'MacosX64',
                            'native-mingw-x64': 'MingwX64'}.get(shard)
                if platform is None or not task.endswith(platform):
                    isolation_errors.append(f'{shard}: wrong Native release platform {task}')
    report = {'legacy_count': len(expected), 'sharded_count': len(actual), 'missing': missing,
              'extra': extra, 'omitted_aggregates': omitted, 'isolation_errors': isolation_errors,
              'shards': {k: sorted(v) for k, v in graphs.items()}}
    (output / 'coverage.json').write_text(json.dumps(report, indent=2) + '\n')
    if missing or extra or isolation_errors:
        raise ValueError(f'Frontend graph mismatch: missing={missing}, extra={extra}, isolation={isolation_errors}')
    print(f'PASS: {len(actual)} tasks preserved; only {len(omitted)} lifecycle/report wrappers omitted')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--plan', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    compare(json.loads(args.plan.read_text()), json.loads(SNAPSHOT.read_text()), args.output)
