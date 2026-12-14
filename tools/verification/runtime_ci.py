#!/usr/bin/env python3
"""Run one disjoint runtime test group, optionally with real-execution resource evidence."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import tempfile
import uuid
import zlib
import xml.etree.ElementTree as ET

from graph import ROOT
from measure import measure

COUNT = 4


def bucket(path, count=COUNT):
    owner = path.replace('\\', '/').split('$', 1)[0].removesuffix('.class')
    return zlib.crc32(owner.encode()) % count


def validate_inventory(inventory, index):
    if inventory['index'] != index or inventory['count'] != COUNT:
        raise ValueError('Unexpected runtime group identity')
    whole, selected = inventory['all'], inventory['selected']
    expected = sorted(path for path in whole if bucket(path) == index)
    if len(whole) != len(set(whole)) or selected != expected:
        raise ValueError('Runtime class partition is incomplete or duplicated')


def discover(cwd):
    directory = cwd / 'runtime/build/runtime-discovery'
    # Gradle cleans its XML output when executing Test; require fresh discovery.
    subprocess.run(['./gradlew', ':runtime:integrationTest', '--test-dry-run', '--no-daemon', '--stacktrace',
                    '-I', str(ROOT / 'backend-kt/ci/runtime-test-discovery.init.gradle')],
                   cwd=cwd, check=True)
    identities = []
    for path in sorted(directory.glob('TEST-*.xml')):
        suite = ET.parse(path).getroot()
        if any(int(suite.get(key, 0)) for key in ('failures', 'errors')):
            raise ValueError('Runtime JUnit discovery failed: ' + str(path))
        for case in suite.findall('testcase'):
            if not case.get('classname') or not case.get('name'):
                raise ValueError('Runtime JUnit discovery returned an unnamed test')
            identities.append(case.get('classname') + '#' + case.get('name'))
    if not identities or len(identities) != len(set(identities)):
        raise ValueError('Runtime JUnit discovery is empty or duplicated')
    destination = cwd / 'runtime/build/reports/verification/runtime-expected-tests.json'
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_text(json.dumps(sorted(identities), indent=2) + '\n')
    return sorted(identities)


def run(index, output, execute_tests=False):
    if index not in range(COUNT):
        raise ValueError('Runtime group index must be 0..3')
    output = output.resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    cwd = ROOT / 'backend-kt/ds-service'
    discover(cwd)
    command = ['./gradlew', ':runtime:integrationTest', '--stacktrace',
               '-I', str(ROOT / 'backend-kt/ci/runtime-test-shards.init.gradle'),
               '-I', str(ROOT / 'backend-kt/ci/test-logging.init.gradle'),
               '-Pverification.runtime.shards=4', '-Pverification.runtime.shard=' + str(index)]
    if not execute_tests:
        subprocess.run(command, cwd=cwd, check=True)
    else:
        marker = 'runtime-' + uuid.uuid4().hex
        with tempfile.TemporaryDirectory(prefix='ds-runtime-measure-') as temporary:
            logback = Path(temporary) / 'logback.xml'
            logback.write_text('''<configuration>
<appender name="STDOUT" class="ch.qos.logback.core.ConsoleAppender"><encoder><pattern>%level %logger - %msg%n</pattern></encoder></appender>
<logger name="tc" level="INFO"/><logger name="org.testcontainers" level="INFO"/>
<root level="WARN"><appender-ref ref="STDOUT"/></root>
</configuration>
''')
            command.extend(['--no-daemon', '--info', '-I', str(ROOT / 'tools/verification/repeat-tests.init.gradle'),
                            '-Dverification.measurement=' + marker,
                            '-Pkotlin.daemon.jvmargs=-Xmx2g -Ddsbuilder.verification.measurement=' + marker,
                            '-Dverification.test.logback=' + str(logback),
                            '-Pverification.runtime.measure=true'])
            report = measure(command, cwd, output, marker=marker,
                             xml_directory=cwd / 'runtime/build/test-results/integrationTest')
        phases = {}
        for phase, nanos in re.findall(r'DS_DB_PREPARE (\w+) (\d+)', output.with_suffix('.log').read_text()):
            entry = phases.setdefault(phase, {'count': 0, 'sum_seconds': 0})
            entry['count'] += 1
            entry['sum_seconds'] += int(nanos) / 1e9
        for entry in phases.values():
            entry['sum_seconds'] = round(entry['sum_seconds'], 3)
        errors = []
        if report['exit'] or report['oom_or_daemon_crash'] or not report['test_ids']:
            errors.append('Runtime tests failed, crashed or did not execute')
        if len(report['test_ids']) != len(set(report['test_ids'])) or any(
                bucket(identity.partition('#')[0].replace('.', '/')) != index for identity in report['test_ids']):
            errors.append('Duplicate test or test outside the selected runtime group')
        if not report['measurement_complete'] or report['peak_sampled_mib'] is None:
            errors.append('Incomplete resource measurement')
        elif report['peak_sampled_mib'] > 8192:
            errors.append('Sampled owned JVM/PostgreSQL RSS exceeds 8 GiB')
        if not {'server', 'template', 'database'}.issubset(phases):
            errors.append('Missing database preparation timing')
        timed_starts = sum(phases.get(phase, {}).get('count', 0) for phase in ('server', 'standalone_server'))
        if timed_starts != len(report['container_ids']):
            errors.append('Not every task-owned PostgreSQL container start has a preparation timer')
        report.update(shard=index, shard_count=COUNT, database_preparation=phases, acceptance_errors=errors,
                      database_timing_method='Shared server/template/database phases, every standalone PostgreSQL start and explicit test Flyway.migrate call; custom fixture SQL and application-triggered migrations are included in test duration, not separate phases; concurrent phase sums are not wall time')
        output.with_suffix('.json').write_text(json.dumps(report, indent=2) + '\n')
        if errors:
            raise RuntimeError('; '.join(errors))
    inventory = json.loads((cwd / 'runtime/build/reports/verification/runtime-shard-inventory.json').read_text())
    validate_inventory(inventory, index)
    print(f'PASS: runtime group {index}, {len(inventory["selected"])} class candidates')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--shard', type=int, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--execute-tests', action='store_true')
    args = parser.parse_args()
    run(args.shard, args.output, args.execute_tests)
