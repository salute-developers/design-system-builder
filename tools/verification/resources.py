#!/usr/bin/env python3
"""Bound CI Gradle resources using the runner's actual RAM and CPU count."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys


def profile(memory_mib, cpus, native=False, frontend=False):
    # Reserve 2 GiB for OS/agents, 1 GiB for Gradle, then ~3 GiB per active worker
    # (Kotlin daemon, test JVM and PostgreSQL). This is a conservative planning
    # estimate; measured runner peaks remain part of acceptance.
    workers = min(2, max(1, cpus), max(1, int((memory_mib-3072)//3072)))
    # Isolated frontend JVM/JS jobs do not run PostgreSQL. With a 1 GiB
    # Gradle heap, one 2 GiB Kotlin daemon and bounded test JVMs, two workers
    # fit the 7 GiB runner; backend retains the conservative DB allowance.
    if frontend and memory_mib >= 7168:
        workers = min(2, max(1, cpus))
    # Kotlin/Native release optimization runs inside the Gradle daemon. Its IR
    # exceeds the JVM-only 1 GiB heap; serialize native work to bound total RSS.
    if native:
        workers = 1
    return {'org.gradle.jvmargs': ('-Xmx3g' if native else '-Xmx1g') + ' -Dfile.encoding=UTF-8',
            'kotlin.daemon.jvmargs': '-Xmx2g', 'org.gradle.workers.max': str(workers),
            'org.gradle.parallel': 'true', 'org.gradle.caching': 'true',
            'org.gradle.configuration-cache': 'false'}


def memory_mib():
    if sys.platform == 'darwin':
        return int(subprocess.check_output(['sysctl', '-n', 'hw.memsize'])) / 1024**2
    return os.sysconf('SC_PAGE_SIZE') * os.sysconf('SC_PHYS_PAGES') / 1024**2


def write_profile(home, settings):
    file = home/'gradle.properties'
    old = file.read_text().splitlines() if file.exists() else []
    keep, skipping = [], False
    for line in old:
        key = line.split('=', 1)[0].strip()
        if not skipping and key not in settings:
            keep.append(line)
            continue
        skipping = len(line)-len(line.rstrip('\\')) & 1 == 1
    home.mkdir(parents=True, exist_ok=True)
    file.write_text('\n'.join(keep+[key+'='+value for key, value in settings.items()])+'\n')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--github', action='store_true')
    parser.add_argument('--native', action='store_true')
    parser.add_argument('--frontend', action='store_true')
    args = parser.parse_args()
    ram, cpus = memory_mib(), os.cpu_count() or 1
    settings = profile(ram, cpus, args.native, args.frontend)
    if args.github:
        homes = sorted({value for key, value in os.environ.items()
                        if value and (key == 'JAVA_HOME' or key.startswith('JAVA_HOME_')) and Path(value).is_dir()})
        if homes:
            settings['org.gradle.java.installations.paths'] = ','.join(homes)
        if os.environ.get('GITHUB_ACTIONS') != 'true':
            raise SystemExit('CI profile writes are restricted to GitHub runners')
        write_profile(Path(os.environ.get('GRADLE_USER_HOME', str(Path.home()/'.gradle'))), settings)
    print(json.dumps({'ram_mib': round(ram), 'cpus': cpus, 'settings': settings}, indent=2))
