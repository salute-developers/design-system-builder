#!/usr/bin/env python3
"""Measure a build on an isolated GitHub runner, including detached JVMs and native children."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
import threading
import time

from measure import docker_rss_mib
from resources import memory_mib


def selected_processes(rows, root, owner):
    selected = {root}
    # Gradle/Kotlin daemons may detach. Include all Java processes of the runner user.
    selected.update(pid for pid, row in rows.items()
                    if row['uid'] == owner and Path(row['executable']).name == 'java')
    while True:
        children = {pid for pid, row in rows.items() if row['parent'] in selected}
        expanded = selected | children
        if expanded == selected:
            break
        selected = expanded
    return {pid: rows[pid] for pid in selected if pid in rows}


def snapshot(root):
    output = subprocess.check_output(['ps', '-axo', 'pid=,ppid=,uid=,rss=,comm='], text=True, timeout=5)
    rows = {}
    for line in output.splitlines():
        pid, parent, uid, rss, executable = line.strip().split(None, 4)
        rows[int(pid)] = {'parent': int(parent), 'uid': int(uid), 'rss_mib': int(rss) / 1024,
                          'executable': executable}
    return selected_processes(rows, root, os.getuid())


def run(command, prefix, budget_mib, containers=False):
    if os.environ.get('GITHUB_ACTIONS') != 'true':
        raise ValueError('This measurement requires an isolated GitHub runner')
    prefix = prefix.resolve()
    prefix.parent.mkdir(parents=True, exist_ok=True)
    stopped = threading.Event()
    samples, errors = [], []
    started = time.monotonic()
    with prefix.with_suffix('.log').open('w') as log:
        process = subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT)
        def monitor():
            while not stopped.is_set():
                try:
                    rows = snapshot(process.pid)
                    jvm = sum(r['rss_mib'] for r in rows.values() if Path(r['executable']).name == 'java')
                    other = sum(r['rss_mib'] for r in rows.values() if Path(r['executable']).name != 'java')
                    docker = sum(docker_rss_mib().values()) if containers else 0
                    samples.append({'seconds': round(time.monotonic()-started, 3), 'jvm_mib': round(jvm, 2),
                                    'children_mib': round(other, 2), 'containers_mib': round(docker, 2),
                                    'total_mib': round(jvm + other + docker, 2), 'processes': len(rows)})
                except (OSError, ValueError, subprocess.SubprocessError) as error:
                    errors.append(str(error))
                stopped.wait(0.5)
        worker = threading.Thread(target=monitor, daemon=True)
        worker.start()
        code = process.wait()
        stopped.set()
        worker.join(timeout=20)
    log_text = prefix.with_suffix('.log').read_text()
    crash = any(word in log_text.lower() for word in ('outofmemoryerror', 'daemon disappeared'))
    peak = max((s['total_mib'] for s in samples), default=None)
    complete = bool(samples) and any(s['jvm_mib'] > 0 for s in samples) and not errors and not worker.is_alive()
    report = {'command': command, 'seconds': round(time.monotonic()-started, 3), 'exit': code,
              'ram_mib': round(memory_mib()), 'budget_mib': budget_mib,
              'peak_sampled_mib': peak, 'measurement_complete': complete, 'sampling_errors': errors,
              'oom_or_daemon_crash': crash, 'samples': samples,
              'method': '0.5s polling of command descendants plus all runner-user Java processes, including detached daemons; all live Docker containers on isolated backend runners; sequential ps/docker samples; shared pages may be counted twice, short spikes and children orphaned between samples may be missed',
              'gradle_profile': {line.partition('=')[0]: line.partition('=')[2] for line in
                  (Path(os.environ.get('GRADLE_USER_HOME', str(Path.home()/'.gradle'))) / 'gradle.properties').read_text().splitlines()
                  if line.partition('=')[0] in ('org.gradle.jvmargs', 'kotlin.daemon.jvmargs',
                      'org.gradle.workers.max', 'org.gradle.parallel', 'org.gradle.caching', 'org.gradle.configuration-cache')}}
    report['accepted'] = complete and code == 0 and not crash and peak <= budget_mib
    prefix.with_suffix('.json').write_text(json.dumps(report, indent=2)+'\n')
    print(json.dumps({k: v for k, v in report.items() if k not in ('samples', 'gradle_profile')}, indent=2))
    if not report['accepted']:
        print('\n'.join(log_text.splitlines()[-60:]), file=sys.stderr)
        return code or 1
    return 0


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--budget-mib', type=int, required=True)
    parser.add_argument('--containers', action='store_true')
    parser.add_argument('command', nargs=argparse.REMAINDER)
    args = parser.parse_args()
    command = args.command[1:] if args.command[:1] == ['--'] else args.command
    if not command or args.budget_mib <= 0:
        parser.error('A command and positive predeclared budget are required')
    raise SystemExit(run(command, args.output, args.budget_mib, args.containers))
