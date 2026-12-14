"""Measure a real command and sampled aggregate JVM/container RSS, preserving raw evidence."""
import json
from pathlib import Path
import re
import subprocess
import threading
import time


def jvm_rss_mib(marker=None, daemon_pids=()):
    output = subprocess.check_output(['ps', '-axo', 'pid=,rss=,command='], text=True, timeout=5)
    total = 0
    for line in output.splitlines():
        parts = line.strip().split(None, 2)
        if len(parts) != 3:
            continue
        pid, rss, command = parts
        executable = command.split(None, 1)[0].rpartition('/')[2]
        if executable == 'java' and (not marker or marker in command or int(pid) in daemon_pids) and any(name in command for name in (
                'GradleDaemon', 'KotlinCompileDaemon', 'GradleWorkerMain', 'gradle-wrapper.jar')):
            total += int(rss) / 1024
    return total


def docker_rss_mib():
    # Let Docker select live containers atomically; passing a stale ID list races with cleanup.
    output = subprocess.check_output(['docker', 'stats', '--no-stream', '--format', '{{json .}}'], text=True, timeout=10)
    memory = {}
    factors = {'B': 1/1024**2, 'KiB': 1/1024, 'MiB': 1, 'GiB': 1024, 'kB': 1000/1024**2, 'MB': 1000**2/1024**2, 'GB': 1000**3/1024**2}
    for line in output.splitlines():
        row = json.loads(line)
        value = row['MemUsage'].split('/')[0].strip()
        match = re.fullmatch(r'([\d.]+)([A-Za-z]+)', value)
        if not match:
            raise ValueError(f'Unrecognized Docker memory value: {value}')
        memory[row['ID']] = float(match[1]) * factors[match[2]]
    return memory


def measure(command, cwd, prefix, marker=None, xml_directory=None):
    prefix = Path(prefix)
    prefix.parent.mkdir(parents=True, exist_ok=True)
    stopped = threading.Event()
    samples, errors = [], []
    def monitor():
        while not stopped.is_set():
            try:
                log_path = prefix.with_suffix('.log')
                text = log_path.read_text() if log_path.exists() else ''
                daemon_pids = {int(pid) for pid in re.findall(r'VERIFICATION_GRADLE_PID=(\d+)', text)}
                java, docker = jvm_rss_mib(marker, daemon_pids), docker_rss_mib()
                samples.append({'at': round(time.monotonic(), 3), 'jvm_mib': round(java, 2),
                                'container_samples_mib': docker})
            except (subprocess.SubprocessError, OSError, ValueError) as error:
                errors.append(str(error))
            stopped.wait(0.5)
    worker = threading.Thread(target=monitor, daemon=True)
    worker.start()
    with prefix.with_suffix('.events').open('w') as events:
        event_process = subprocess.Popen(['docker', 'events', '--format', '{{json .}}', '--filter', 'event=start',
                                         '--filter', 'label=org.testcontainers'], stdout=events, stderr=subprocess.DEVNULL)
        start = time.monotonic()
        with prefix.with_suffix('.log').open('w') as log:
            result = subprocess.run(command, cwd=cwd, stdout=log, stderr=subprocess.STDOUT)
        seconds = time.monotonic()-start
        events_available = event_process.poll() is None
        if events_available:
            event_process.terminate()
        try:
            event_process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            event_process.kill()
            event_process.wait()
    stopped.set(); worker.join()
    ids, tests = set(), []
    if xml_directory:
        import xml.etree.ElementTree as ET
        for xml in Path(xml_directory).glob('TEST-*.xml'):
            text = xml.read_text()
            ids.update(re.findall(r'Container postgres:[^\n]*? is starting: ([a-f0-9]{64})', text))
            suite = ET.fromstring(text)
            if int(suite.get('failures', 0)) or int(suite.get('errors', 0)) or int(suite.get('skipped', 0)):
                errors.append('Failed or skipped test in '+xml.name)
            tests.extend(case.get('classname', '')+'#'+case.get('name', '') for case in suite.findall('testcase'))
    if not ids:
        errors.append('No task-owned PostgreSQL container IDs found; Docker memory/start count unverified')
    for sample in samples:
        memory = sum(value for key, value in sample.pop('container_samples_mib').items()
                     if any(own.startswith(key) for own in ids))
        sample['postgres_mib'] = round(memory, 2)
        sample['total_mib'] = round(sample['jvm_mib']+memory, 2)
    starts = None
    if events_available and ids:
        starts = sum(1 for line in prefix.with_suffix('.events').read_text().splitlines()
                     if json.loads(line).get('Actor', {}).get('ID') in ids)
    log = prefix.with_suffix('.log').read_text()
    report = {'command': command, 'cwd': str(cwd), 'seconds': round(seconds, 3), 'exit': result.returncode,
              'postgres_starts': starts, 'test_ids': sorted(tests), 'container_ids': sorted(ids), 'samples': samples, 'sampling_errors': errors,
              'peak_sampled_mib': max((s['total_mib'] for s in samples), default=None),
              'memory_method': 'task-marker worker/Kotlin RSS + explicit Gradle daemon PID + task-owned PostgreSQL IDs from XML logs; 0.5s polling plus docker stats latency; may miss shorter spikes',
              'measurement_complete': bool(samples and ids and not errors),
              'oom_or_daemon_crash': any(text in log.lower() for text in ('outofmemoryerror', 'daemon disappeared'))}
    prefix.with_suffix('.json').write_text(json.dumps(report, indent=2)+'\n')
    return report
