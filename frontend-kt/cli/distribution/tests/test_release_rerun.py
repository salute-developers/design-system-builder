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
        result = subprocess.run([sys.executable, str(DIST / 'release_rerun.py')], input=jobs, text=True,
                                capture_output=True, check=True)
        self.assertEqual('rerun: Release Native tests / macosArm64\n', result.stdout)


if __name__ == '__main__':
    unittest.main()
