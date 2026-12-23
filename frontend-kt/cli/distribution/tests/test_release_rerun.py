import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import unittest

DIST = Path(__file__).resolve().parents[1]
FIXTURES = Path(__file__).resolve().parent / 'fixtures' / 'rerun'
spec = importlib.util.spec_from_file_location('release_rerun', DIST / 'release_rerun.py')
release_rerun = importlib.util.module_from_spec(spec)
spec.loader.exec_module(release_rerun)


def decision(fixture):
    return release_rerun.decide(json.loads((FIXTURES / fixture).read_text())['jobs'])


class ReleaseRerunTest(unittest.TestCase):
    # Ответы GitHub API прошлых выпусков CLI.
    def test_native_tests_without_runner_are_rerun(self):
        self.assertEqual('rerun: Release Native tests / macosArm64', decision('run-50079224183-attempt-1.json'))

    def test_several_jobs_without_runner_are_rerun(self):
        self.assertTrue(decision('run-49585302056-attempt-2.json').startswith('rerun: smoke (macos-15, macos-arm64), '))

    def test_failed_publish_is_not_rerun(self):
        self.assertEqual('skip: publish=failure', decision('run-50079224183-attempt-2.json'))

    def test_real_failure_next_to_missing_runner_is_not_rerun(self):
        self.assertEqual('skip: smoke (windows-2022, windows-x64)=failure', decision('run-49585302056-attempt-1.json'))

    def test_successful_attempt_needs_nothing(self):
        self.assertTrue(decision('run-50687602497-attempt-3.json').startswith('none: '))

    def test_cancelled_after_start_is_not_rerun(self):
        started = {'name': 'smoke', 'conclusion': 'cancelled', 'runner_name': 'GitHub Actions 1', 'steps': []}
        with_steps = {'name': 'smoke', 'conclusion': 'cancelled', 'runner_name': None, 'steps': [{'name': 'Set up job'}]}
        self.assertTrue(release_rerun.decide([started]).startswith('skip: '))
        self.assertTrue(release_rerun.decide([with_steps]).startswith('skip: '))

    def test_command_line_reads_stdin(self):
        jobs = (FIXTURES / 'run-50079224183-attempt-1.json').read_text()
        result = subprocess.run([sys.executable, str(DIST / 'release_rerun.py'), 'decide'], input=jobs, text=True,
                                capture_output=True, check=True)
        self.assertEqual('rerun: Release Native tests / macosArm64\n', result.stdout)


STARVED = {'jobs': [{'name': 'smoke (macos-15)', 'conclusion': 'cancelled', 'runner_name': '', 'steps': []},
                    {'name': 'publish', 'conclusion': 'skipped', 'runner_name': None, 'steps': []}]}
REAL = {'jobs': [{'name': 'publish', 'conclusion': 'failure', 'runner_name': 'GitHub Actions 1', 'steps': [{}]}]}


class FakeGitHub:
    """Отдаёт состояния запуска по очереди; задачи попытки берутся из словаря по номеру."""

    def __init__(self, runs, jobs):
        self.runs = list(runs)
        self.jobs = jobs
        self.calls = []

    def __call__(self, method, path):
        self.calls.append((method, path))
        if method == 'POST':
            return {}
        if '/attempts/' in path:
            return self.jobs[int(path.split('/attempts/')[1].split('/')[0])]
        return self.runs.pop(0) if len(self.runs) > 1 else self.runs[0]

    def reruns(self):
        return [path for method, path in self.calls if method == 'POST']


def run(attempt, status='completed', conclusion='failure'):
    return {'run_attempt': attempt, 'status': status, 'conclusion': conclusion}


class ReleaseRerunWatchTest(unittest.TestCase):
    def watch(self, api):
        sleeps = []
        release_rerun.watch(api, 7, sleep=sleeps.append, log=lambda message: None)
        return sleeps

    def test_reruns_twice_while_runners_are_missing(self):
        api = FakeGitHub([run(1), run(1), run(1, 'completed'), run(2, 'in_progress'), run(2),
                          run(2), run(2), run(3)], {1: STARVED, 2: STARVED, 3: STARVED})
        sleeps = self.watch(api)
        self.assertEqual(['runs/7/rerun-failed-jobs'] * 2, api.reruns())
        self.assertEqual([60, 60, 60, 60], sleeps)

    def test_stops_when_rerun_succeeds(self):
        api = FakeGitHub([run(1), run(1), run(2, 'completed', 'success')], {1: STARVED})
        self.watch(api)
        self.assertEqual(1, len(api.reruns()))

    def test_manual_attempt_seen_right_after_rerun_stops_waiting(self):
        # Ручная попытка №3 видна при первом же опросе после запуска №2.
        api = FakeGitHub([run(1), run(1), run(3, 'in_progress')], {1: STARVED})
        sleeps = self.watch(api)
        self.assertEqual(1, len(api.reruns()))
        self.assertEqual([60], sleeps)

    def test_attempt_changed_before_rerun_is_left_alone(self):
        for changed in (run(2, 'in_progress', None), run(1, 'completed', 'success')):
            with self.subTest(changed=changed):
                api = FakeGitHub([run(1), changed], {1: STARVED})
                self.watch(api)
                self.assertEqual([], api.reruns())

    def test_real_failure_and_attempt_limit_are_not_rerun(self):
        api = FakeGitHub([run(1)], {1: REAL})
        self.watch(api)
        self.assertEqual([], api.reruns())
        api = FakeGitHub([run(6)], {6: STARVED})
        self.watch(api)
        self.assertEqual([], api.reruns())


if __name__ == '__main__':
    unittest.main()
