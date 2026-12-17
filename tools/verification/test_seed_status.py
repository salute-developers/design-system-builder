import json
from pathlib import Path
import subprocess
import sys
import unittest

from seed_status import NIGHTLY, WEEKLY, errors, expected


class SeedStatusTest(unittest.TestCase):
    def test_missing_selection_preserves_plan_failure(self):
        for result, message in [('failure', 'plan did not succeed'), ('cancelled', 'plan did not succeed'),
                                ('success', 'Missing or invalid verification selection')]:
            with self.subTest(result=result):
                env = dict(EVENT_NAME='pull_request', SCHEDULE='', PLATFORM='', VERIFICATION_SELECTION='',
                           VERIFICATION_NEEDS=json.dumps({'plan': {'result': result}}))
                completed = subprocess.run([sys.executable, Path(__file__).with_name('seed_status.py')],
                                           env=env, capture_output=True, text=True)
                self.assertEqual(1, completed.returncode)
                self.assertEqual(message, completed.stderr.strip())

    def test_events(self):
        compose = {'files', 'strictacode', 'javascript-metrics', 'full'}
        web = {'web-files', 'web-full'}
        for event, schedule, platform, selected in [
            ('pull_request', '', '', {'web-files'}), ('push', '', '', {'web-files'}),
            ('schedule', WEEKLY, '', {'upstream'}), ('schedule', NIGHTLY, '', compose | web),
            ('workflow_dispatch', '', 'web', web), ('workflow_dispatch', '', 'compose', compose),
            ('workflow_dispatch', '', 'both', compose | web),
        ]:
            with self.subTest(event=event, schedule=schedule, platform=platform):
                flags = expected(event, schedule, platform, dict(seed_compose=False, seed_web=True))
                self.assertEqual(selected, {k for k, v in flags.items() if v})
                needs = {k: {'result': 'success' if v else 'skipped'} for k, v in flags.items()}
                needs['plan'] = {'result': 'success'}
                self.assertEqual([], errors(needs, flags))
                for name in selected | {'plan'}:
                    for state in ('failure', 'cancelled', 'skipped'):
                        self.assertTrue(errors(dict(needs, **{name: {'result': state}}), flags))

    def test_unrelated_pr(self):
        flags = expected('pull_request', '', '', dict(seed_compose=False, seed_web=False))
        self.assertFalse(any(flags.values()))
        with self.assertRaises(KeyError):
            expected('pull_request', '', '', {})
