#!/usr/bin/env python3
"""Run one explicitly selected HTTP/DB acceptance sample, never an automatic A/B."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import tempfile
import time
import uuid

from graph import ROOT
from measure import measure

CLASSES = ('ColorTokenGradientHttpPostgresIntegrationTest', 'ComposeBaselineHttpPostgresIntegrationTest')


def run(forks, output):
    output = output.resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    marker = 'http-db-' + uuid.uuid4().hex
    compiler = '-Pkotlin.daemon.jvmargs=-Xmx2g -Ddsbuilder.verification.measurement=' + marker
    cwd = ROOT / 'backend-kt/ds-service'
    prepare = ['./gradlew', ':runtime:compileTestKotlin', '--no-daemon', compiler]
    started = time.monotonic()
    with output.with_suffix('.prepare.log').open('w') as stream:
        subprocess.run(prepare, cwd=cwd, stdout=stream, stderr=subprocess.STDOUT, check=True)
    preparation_seconds = time.monotonic() - started
    with tempfile.TemporaryDirectory(prefix='ds-http-acceptance-') as temporary:
        init = Path(temporary) / 'acceptance.init.gradle'
        # Control the candidate class files too: --tests can distribute filtered-out
        # candidates across forks, leaving both chosen classes on the same worker.
        patterns = ', '.join("'**/" + name + ".class'" for name in CLASSES)
        init.write_text('''allprojects {
    tasks.withType(Test).matching { it.name == 'integrationTest' }.configureEach {
        setIncludes([''' + patterns + '''])
        doFirst { println('EFFECTIVE_INTEGRATION_FORKS=' + maxParallelForks) }
        beforeTest { d -> println('HTTP_DB_START ' + System.currentTimeMillis() + ' ' + d.className) }
        afterTest { d,r -> println('HTTP_DB_END ' + System.currentTimeMillis() + ' ' + d.className) }
    }
}
''')
        logback = Path(temporary) / 'logback.xml'
        logback.write_text('''<configuration>
<appender name="STDOUT" class="ch.qos.logback.core.ConsoleAppender"><encoder><pattern>%level %logger - %msg%n</pattern></encoder></appender>
<logger name="tc" level="INFO"/><logger name="org.testcontainers" level="INFO"/>
<root level="WARN"><appender-ref ref="STDOUT"/></root>
</configuration>
''')
        command = ['./gradlew', ':runtime:integrationTest', '--no-daemon', '--max-workers=2',
                   '-PintegrationForks=' + str(forks), compiler, '-I', str(init),
                   '-I', str(ROOT / 'tools/verification/repeat-tests.init.gradle'),
                   '-Dverification.measurement=' + marker,
                   '-Dverification.test.logback=' + str(logback), '--info']
        report = measure(command, cwd, output, marker=marker,
                         xml_directory=cwd / 'runtime/build/test-results/integrationTest')
    observed = {value.partition('#')[0].rpartition('.')[2] for value in report['test_ids']}
    errors = []
    if report['exit']:
        errors.append('Gradle failed')
    if observed != set(CLASSES):
        errors.append('Selected classes did not execute completely: ' + str(sorted(observed)))
    events = re.findall(r'HTTP_DB_(START|END) (\d+) (\S+)', output.with_suffix('.log').read_text())
    intervals = {}
    for phase, timestamp, name in events:
        times = intervals.setdefault(name.rpartition('.')[2], [None, None])
        index = 0 if phase == 'START' else 1
        value = int(timestamp)
        times[index] = value if times[index] is None else (min if index == 0 else max)(times[index], value)
    overlap = (set(intervals) == set(CLASSES) and all(None not in v for v in intervals.values()) and
               max(v[0] for v in intervals.values()) < min(v[1] for v in intervals.values()))
    if forks == 2 and not overlap:
        errors.append('No actual overlap of selected classes')
    if report['postgres_starts'] != forks:
        errors.append('Expected one owned PostgreSQL per useful fork')
    if not report['measurement_complete']:
        errors.append('Memory/container sampling incomplete')
    if report['peak_sampled_mib'] is None or report['peak_sampled_mib'] > 8192:
        errors.append('Sampled task JVM/PostgreSQL RSS exceeds the 8 GiB acceptance budget')
    report.update(preparation_command=prepare, preparation_seconds=round(preparation_seconds, 3),
                  requested_forks=forks, class_intervals_ms=intervals, overlapping_classes=overlap,
                  acceptance_errors=errors,
                  memory_method='marker-owned test/compiler/wrapper JVM RSS plus explicit Gradle daemon PID and owned PostgreSQL IDs; 0.5s polling plus docker stats latency; may miss shorter spikes; shared RSS can be double-counted')
    output.with_suffix('.json').write_text(json.dumps(report, indent=2) + '\n')
    if errors:
        raise RuntimeError('; '.join(errors))
    print(f"PASS: {len(report['test_ids'])} tests, {report['seconds']} s, {report['peak_sampled_mib']} MiB sampled RSS")


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--forks', type=int, choices=[1, 2], required=True)
    parser.add_argument('--output', type=Path, required=True, help='Local report prefix')
    args = parser.parse_args()
    run(args.forks, args.output)
