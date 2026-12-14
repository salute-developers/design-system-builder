"""Ownership checks for aggregate RSS on an isolated runner."""
import unittest
from profile_measure import selected_processes


class ProcessSelectionTest(unittest.TestCase):
    def test_detached_jvm_and_native_descendants_are_counted_once(self):
        def row(parent, executable, uid=501):
            return {'parent': parent, 'executable': executable, 'uid': uid, 'rss_mib': 1}
        rows = {10: row(1, 'python3'), 11: row(10, 'java'), 12: row(11, 'clang'),
                13: row(12, 'ld'), 20: row(1, '/jdk/bin/java'), 21: row(20, 'node'),
                30: row(1, 'node'), 40: row(1, 'java', uid=502)}
        self.assertEqual(set(selected_processes(rows, 10, 501)), {10, 11, 12, 13, 20, 21})

    def test_exited_command_still_includes_detached_compiler(self):
        rows = {20: {'parent': 1, 'executable': 'java', 'uid': 501, 'rss_mib': 10}}
        self.assertEqual(set(selected_processes(rows, 10, 501)), {20})
