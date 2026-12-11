import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import cache_budget
import graph
import plan
import resources
import run
import status


class FrontendShardsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.snapshot = json.loads(graph.SNAPSHOT.read_text())

    def test_full_selection_preserves_all_exported_tasks_and_delivery(self):
        result = plan.select([], self.snapshot, full=True, validate=False)
        shards = result['frontend_shards']
        self.assertEqual(set(shards), {'jvm', 'js', 'metadata', 'native-macos-arm64',
                                      'native-macos-x64', 'native-mingw-x64', 'ide'})
        union = {t for tasks in shards.values() for t in tasks}
        self.assertEqual(len(union), sum(map(len, shards.values())))
        self.assertEqual(union, set(result['tasks']['frontend-kt']['ci']))
        for node in self.snapshot['nodes'].values():
            if node['build'] == 'frontend-kt':
                self.assertTrue(set(node['ci_tasks']).issubset(union))
        self.assertIn(':cli:npmPackCliNodeSmoke', shards['js'])
        self.assertIn(':cli:jvmIntegrationTest', shards['jvm'])
        self.assertIn(':plugins:android-studio:integrationTest', shards['ide'])
        self.assertIn(':plugins:android-studio:buildPlugin', shards['ide'])
        for platform, shard in [('MacosArm64', 'native-macos-arm64'), ('MacosX64', 'native-macos-x64'),
                                ('MingwX64', 'native-mingw-x64')]:
            self.assertIn(':cli:linkReleaseExecutable' + platform, shards[shard])
            self.assertIn(':cli:' + platform[0].lower() + platform[1:] + 'Test', shards[shard])
        self.assertFalse(any(t.rsplit(':', 1)[-1] in {'build', 'check', 'allTests'} for t in union))

    def test_dependency_change_does_not_create_ide_shard(self):
        result = plan.select(['frontend-kt/feature-status/src/commonMain/kotlin/Status.kt'],
                             self.snapshot, validate=False)
        self.assertNotIn('ide', result['frontend_shards'])
        self.assertIn(':mcp-node:jsNodeTest', result['frontend_shards']['js'])

    def test_new_check_is_retained_without_a_task_name_allowlist(self):
        import copy
        snapshot = copy.deepcopy(self.snapshot)
        snapshot['nodes']['frontend-kt/feature-status']['ci_tasks'].append(':feature-status:newContractCheck')
        result = plan.select(['frontend-kt/feature-status/src/commonMain/kotlin/Status.kt'], snapshot, validate=False)
        self.assertIn(':feature-status:newContractCheck', result['frontend_shards']['jvm'])

    def test_docs_empty_and_stale_model_fails_safe(self):
        result = plan.select(['README.md'], self.snapshot, validate=False)
        self.assertEqual(result['frontend_shards'], {})
        stale = dict(self.snapshot, inputs={})
        self.assertEqual(plan.select([], stale)['frontend_shards'], {'fallback': [':verifyFull']})

    def test_execution_is_scoped_and_only_ide_receives_jcef(self):
        result = plan.select([], self.snapshot, full=True, validate=False)
        for shard, tasks in result['frontend_shards'].items():
            with patch.object(run.subprocess, 'run') as invoke:
                run.execute(result, 'frontend-kt', 'ci', shard=shard)
            argv = invoke.call_args.args[0]
            self.assertEqual(argv[1:-2], tasks)
            self.assertEqual(argv[-1], '-PidePluginUseJcefRuntime=' + str(shard == 'ide').lower())
        with self.assertRaises(ValueError):
            run.execute(result, 'frontend-kt', 'ci', shard='missing')

    def test_any_matrix_failure_is_rejected_by_final_gate(self):
        for outcome in ('failure', 'cancelled', 'skipped', 'missing'):
            needs = {'plan': {'result': 'success'}, 'validation': {'result': outcome}}
            self.assertTrue(status.validate(needs, {'frontend': True}, {'validation': 'frontend'}))

    def test_jvm_parallelism_does_not_change_native_or_backend_budget(self):
        self.assertEqual(resources.profile(7168, 3, frontend=True)['org.gradle.workers.max'], '2')
        self.assertEqual(resources.profile(7168, 3)['org.gradle.workers.max'], '1')
        self.assertEqual(resources.profile(7168, 3, frontend=True, native=True)['org.gradle.workers.max'], '1')
        self.assertEqual(resources.profile(4096, 3, frontend=True)['org.gradle.workers.max'], '1')


class CacheBudgetTest(unittest.TestCase):
    def test_only_old_content_entries_are_trimmed_to_budget(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            for i in range(3):
                entry = directory / ('%032x' % i)
                entry.write_bytes(b'x' * 10)
                os.utime(entry, (i + 1, i + 1))
            for name in ('build-cache-1.lock', 'gc.properties', 'journal-1'):
                (directory / name).write_bytes(b'preserve')
            result = cache_budget.trim(directory, 15)
            self.assertEqual(result['after_bytes'], 10)
            self.assertEqual(result['removed_entries'], 2)
            self.assertTrue((directory / ('%032x' % 2)).exists())
            self.assertEqual((directory / 'build-cache-1.lock').read_bytes(), b'preserve')
            self.assertTrue((directory / 'gc.properties').exists())
            self.assertTrue((directory / 'journal-1').exists())

    def test_missing_and_under_budget_caches_are_noops(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.assertEqual(cache_budget.trim(Path(tmp) / 'missing', 1)['removed_entries'], 0)
            entry = Path(tmp) / ('a' * 32)
            entry.write_bytes(b'x')
            self.assertEqual(cache_budget.trim(Path(tmp), 2)['removed_entries'], 0)


if __name__ == '__main__':
    unittest.main()
