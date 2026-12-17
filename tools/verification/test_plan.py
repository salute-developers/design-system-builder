import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import graph
import ide_archive
import plan
import status


class SelectionTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.snapshot = json.loads(graph.SNAPSHOT.read_text())

    def select(self, path):
        return plan.select([path], self.snapshot, validate=False)

    def test_real_frontend_consumers_do_not_include_ide(self):
        selected = self.select('frontend-kt/feature-status/src/commonMain/kotlin/Status.kt')
        self.assertEqual(set(selected['selected']), {'frontend-kt/feature-status', 'frontend-kt/cli',
                         'frontend-kt/mcp-server-core', 'frontend-kt/mcp-node'})
        self.assertFalse(selected['jobs']['ide'])
        self.assertFalse(any('android-studio' in t for t in selected['tasks']['frontend-kt']['ci']))
        self.assertFalse(any('android-studio' in t for t in selected['codeql']['frontend-kt']))

    def test_independent_case_rejects_an_omitted_model_edge(self):
        import copy
        mutated = copy.deepcopy(self.snapshot)
        mutated['nodes']['frontend-kt/mcp-server-core']['dependencies'].remove('frontend-kt/feature-status')
        result = plan.select(['frontend-kt/feature-status/src/commonMain/kotlin/Status.kt'], mutated, validate=False)
        expected = {'frontend-kt/feature-status', 'frontend-kt/cli', 'frontend-kt/mcp-server-core', 'frontend-kt/mcp-node'}
        with self.assertRaises(AssertionError):
            self.assertEqual(set(result['selected']), expected)

    def test_composite_coordinate_reaches_monolith(self):
        selected = self.select('backend-kt/authorization-core/src/main/kotlin/Authorization.kt')
        self.assertTrue({'backend-kt/app', 'backend-kt/ds-service/runtime',
                         'backend-kt/projects-service/feature-projects'}.issubset(selected['selected']))
        self.assertFalse(selected['jobs']['frontend'])

    def test_runtime_groups_follow_real_selection_and_fallback(self):
        selected = self.select('backend-kt/authorization-core/src/main/kotlin/Authorization.kt')
        self.assertTrue(selected['jobs']['backend_runtime'])
        self.assertFalse(self.select('openspec/specs/example/spec.md')['jobs']['backend_runtime'])
        self.assertFalse(self.select('frontend-kt/feature-status/src/commonMain/kotlin/Status.kt')['jobs']['backend_runtime'])
        full = plan.select([], self.snapshot, full=True, validate=False)
        self.assertTrue(full['jobs']['backend_runtime'])

    def test_client_does_not_select_cli_or_figma(self):
        selected = self.select('js/apps/client/src/Page.tsx')
        self.assertEqual(selected['packages'], ['js/apps/client'])
        self.assertFalse(selected['selected'])

    def test_agent_process_documents_still_select_process_checks(self):
        selected = self.select('.agents/skills/dsbuilder-task-workflow/SKILL.md')
        self.assertTrue(selected['jobs']['process'])
        self.assertEqual(selected['contours'], [])

    def test_docs_never_start_product_checks(self):
        selected = self.select('openspec/changes/example/design.md')
        self.assertEqual(selected['contours'], [])
        self.assertFalse(selected['jobs']['ide'])
        self.assertTrue(selected['jobs']['openspec'])

    def test_common_inputs_and_deleted_module_expand(self):
        for path in ('frontend-kt/build-system/build.gradle.kts',
                     'frontend-kt/deleted-module/src/Foo.kt', 'frontend-kt/plugins/new-tool/input.js',
                     'frontend-kt/settings.gradle.kts'):
            with self.subTest(path=path):
                self.assertTrue(self.select(path)['jobs']['ide'])

    def test_contract_and_delivery_edges(self):
        selected = self.select('backend-kt/preview/contract/schema.json')
        self.assertTrue(selected['jobs']['contract'])
        self.assertTrue(selected['jobs']['client'])
        self.assertTrue(self.select('backend-kt/docker/minio/Dockerfile')['jobs']['delivery'])

    def test_backend_seed_inputs_select_fast_compose_check(self):
        for path in ('backend-kt/ds-service/feature-components/src/main/resources/compose-component-seeds.json',
                     'backend-kt/ds-service/runtime/src/test/resources/compose-seed/core-import.json'):
            with self.subTest(path=path):
                selected = self.select(path)
                self.assertTrue(selected['jobs']['seed_compose'])
                self.assertTrue(selected['jobs']['backend'])
                self.assertTrue(selected['jobs']['client'])

    def test_seed_selection_is_independent_of_gradle_scope(self):
        for path in ('.verification/module-graph.json', 'tools/verification/plan.py',
                     'local-dev/test_publish_documentation.py', 'js/apps/client/src/features/aiChat/card.html'):
            jobs = self.select(path)['jobs']
            self.assertFalse(jobs['seed_compose'] or jobs['seed_web'], path)

    def test_platform_inputs_and_fallback(self):
        web = 'local-dev/web-preview/preview-web-plugin.zip'
        compose = 'local-dev/design-system/theme/deleted.json'
        for paths, full, expected in (([web], False, (False, True)), ([compose], False, (True, False)),
                                      ([web, compose], False, (True, True)), ([], True, (True, True)),
                                      (['.github/workflows/validate-compose-seed.yml'], False, (True, True))):
            jobs = plan.select(paths, self.snapshot, validate=False, full=full)['jobs']
            self.assertEqual((jobs['seed_compose'], jobs['seed_web']), expected, paths)

    def test_shared_mcp_widget_selects_generator_and_consumers(self):
        selected = self.select('js/apps/client/src/features/aiChat/card.html')
        self.assertIn('js/apps/client', selected['packages'])
        self.assertTrue({'frontend-kt/mcp-server-core', 'frontend-kt/mcp-node',
                         'frontend-kt/cli'}.issubset(selected['selected']))
        self.assertFalse(selected['jobs']['backend'])
        self.assertFalse(selected['jobs']['ide'])

    def test_external_fixture_consumers_are_selected(self):
        selected = self.select('js/cli/src/web-mapping/__fixtures__/variation-core-rules.json')
        self.assertIn('backend-kt/ds-service/feature-components', selected['selected'])
        self.assertIn('backend-kt/ds-service/runtime', selected['selected'])
        self.assertIn('js/cli', selected['packages'])
        for path in ('local-dev/design-system/components/meta.json',
                     'local-dev/compose-preview/preview-compose-plugin.zip',
                     'backend-kt/ds-service/feature-components/src/main/resources/compose-component-seeds.json',
                     'backend-kt/ds-service/runtime/src/test/resources/compose-seed/core-import.json'):
            with self.subTest(path=path):
                self.assertIn('frontend-kt/feature-components', self.select(path)['selected'])

    def test_packaged_markdown_is_checked_even_when_deleted(self):
        selected = self.select('frontend-kt/cli/USAGE.md')
        self.assertIn('frontend-kt/cli', selected['selected'])
        self.assertTrue(selected['jobs']['delivery'])
        self.assertIn(':cli:npmPackCliNodeSmoke', selected['tasks']['frontend-kt']['ci'])
        self.assertNotIn('native-macos-arm64', selected['frontend_shards'])
        self.assertIn('native-macos-arm64', selected['deferred_frontend_shards'])
        self.assertEqual(self.select('frontend-kt/cli/README.md')['contours'], [])

    def test_production_compose_selects_its_backend_and_identity_services(self):
        selected = self.select('docker-compose.prod.yml')
        self.assertEqual(selected['contours'], ['backend-kt'])
        self.assertTrue({'backend-kt/app', 'backend-kt/ds-service/runtime',
                         'backend-kt/identity-gateway/runtime'}.issubset(selected['selected']))
        self.assertFalse(selected['frontend_shards'])
        self.assertFalse(any('unknown input' in reason for reason in selected['reasons']))

    def test_codeql_configuration_selects_every_analysis_language(self):
        for path in ('.github/workflows/codeql.yml', '.github/codeql/config.yml'):
            with self.subTest(path=path):
                selected = self.select(path)
                self.assertEqual(set(selected['languages']), {'javascript-typescript', 'python', 'actions'})
                self.assertTrue(selected['jobs']['backend'])
                self.assertTrue(selected['jobs']['frontend'])

    def test_unknown_input_is_not_empty(self):
        self.assertTrue(self.select('some-new-tool.sh')['jobs']['backend'])
        self.assertTrue(self.select('some-new-tool.sh')['jobs']['frontend'])

    def test_missing_graph_fingerprint_expands(self):
        snapshot = dict(self.snapshot, inputs={})
        selected = plan.select([], snapshot)
        self.assertTrue(selected['jobs']['backend'])
        self.assertTrue(selected['jobs']['frontend'])

    def test_selected_tasks_keep_integration_and_packaging(self):
        selected = self.select('backend-kt/ds-service/runtime/src/main/kotlin/Foo.kt')
        self.assertIn(':ds-service:runtime:build', selected['tasks']['backend-kt']['ci'])
        self.assertIn(':ds-service:runtime:test', selected['tasks']['backend-kt']['fast'])
        # build includes check/integrationTest via the actual convention; not a new exclusion.
        self.assertNotIn(':ds-service:runtime:integrationTest', selected['tasks']['backend-kt']['fast'])

    def test_full_fast_never_selects_root_frontend_test_aggregate(self):
        selected = plan.select([], self.snapshot, full=True, validate=False)
        self.assertNotIn(':test', selected['tasks']['frontend-kt']['fast'])
        self.assertNotIn(':build', selected['tasks']['frontend-kt']['fast'])
        self.assertIn(':cli:jvmTest', selected['tasks']['frontend-kt']['fast'])

    def test_planning_never_executes_gradle(self):
        with patch.object(subprocess, 'run', side_effect=AssertionError('unexpected process')):
            self.select('frontend-kt/feature-status/src/commonMain/kotlin/Status.kt')


class DiffTest(unittest.TestCase):
    def test_renames_untracked_and_push_range(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            def git(*args):
                return subprocess.check_output(['git', '-C', tmp, *args], stderr=subprocess.DEVNULL)
            git('init'); git('config', 'user.email', 'test@example.invalid'); git('config', 'user.name', 'test')
            (root/'old file.kt').write_text('test\n')
            git('add', '.'); git('commit', '-m', 'base')
            base = git('rev-parse', 'HEAD').decode().strip()
            (root/'old file.kt').rename(root/'new file.kt')
            git('add', '.'); git('commit', '-m', 'move')
            with patch.object(plan, 'ROOT', root):
                self.assertEqual(plan.changed_paths(base), ['new file.kt', 'old file.kt'])
                (root/'untracked.kt').write_text('test')
                self.assertIn('untracked.kt', plan.changed_paths(base, local=True))


class StatusTest(unittest.TestCase):
    def test_selected_job_must_succeed(self):
        for result in ('failure', 'cancelled', 'skipped', 'missing'):
            self.assertTrue(status.validate({'plan': {'result': 'success'}, 'tests': {'result': result}},
                                            {'module': True}, {'tests': 'module'}))
        self.assertFalse(status.validate({'plan': {'result': 'success'}, 'tests': {'result': 'success'}},
                                         {'module': True}, {'tests': 'module'}))

    def test_missing_plan_cannot_be_a_successful_empty_plan(self):
        self.assertTrue(status.validate({}, {}, {}))
        self.assertFalse(status.validate({'plan': {'result': 'success'}, 'tests': {'result': 'skipped'}},
                                         {'module': False}, {'tests': 'module'}))


class GraphExportTest(unittest.TestCase):
    def test_file_dependency_reaches_other_project(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            builds = root/'exports'; builds.mkdir()
            for contour in ('backend-kt', 'frontend-kt'):
                (root/contour).mkdir()
                projects = [{'path': ':', 'directory': contour, 'coordinate': 'root:'+contour, 'dependencies': [], 'tasks': []}]
                if contour == 'frontend-kt':
                    projects += [
                        {'path': ':lib', 'directory': contour+'/lib', 'coordinate': 'g:lib', 'dependencies': [], 'tasks': []},
                        {'path': ':app', 'directory': contour+'/app', 'coordinate': 'g:app',
                         'dependencies': [{'files': [contour+'/lib/build/classes']}], 'tasks': []},
                    ]
                (builds/(contour+'.json')).write_text(json.dumps({'directory': contour, 'projects': projects}))
            model = graph.combine(builds, root)
            self.assertEqual(model['nodes']['frontend-kt/app']['dependencies'], ['frontend-kt/lib'])


class ResourcesTest(unittest.TestCase):
    def test_small_runner_uses_one_worker_and_large_runner_is_capped(self):
        import resources
        self.assertEqual(resources.profile(7168, 3)['org.gradle.workers.max'], '1')
        self.assertEqual(resources.profile(16384, 16)['org.gradle.workers.max'], '2')
        self.assertEqual(resources.profile(16384, 1)['org.gradle.workers.max'], '1')

    def test_profile_preserves_unrelated_properties(self):
        import resources
        with tempfile.TemporaryDirectory() as tmp:
            home = Path(tmp)
            (home/'gradle.properties').write_text('custom=value\norg.gradle.workers.max=20\n')
            resources.write_profile(home, resources.profile(7168, 3))
            text = (home/'gradle.properties').read_text()
            self.assertIn('custom=value', text)
            self.assertIn('org.gradle.workers.max=1', text)
            self.assertNotIn('org.gradle.workers.max=20', text)

    def test_native_release_reserves_gradle_heap_and_serializes_workers(self):
        import resources
        for ram in (7168, 16384):
            native = resources.profile(ram, 16, native=True)
            self.assertIn('-Xmx3g', native['org.gradle.jvmargs'])
            self.assertEqual(native['org.gradle.workers.max'], '1')
            self.assertIn('-Xmx1g', resources.profile(ram, 16)['org.gradle.jvmargs'])


class KotlinMetricsTest(unittest.TestCase):
    def test_projection_preserves_current_untracked_sources_but_not_ignored_builds(self):
        from kotlin_metrics import project_sources
        with tempfile.TemporaryDirectory() as tmp:
            source, target = Path(tmp)/'source', Path(tmp)/'projection'
            for name in ('src/Foo.kt', 'new-module/Untracked.kt', 'test/ExistingTest.kt',
                         'build/generated/Skip.kt', '.gradle/cache/Skip.kt', 'image.png', '.strictacode.yml'):
                path = source/name; path.parent.mkdir(parents=True, exist_ok=True); path.write_text(name)
            self.assertEqual(project_sources(source, target), 3)
            self.assertEqual((target/'new-module/Untracked.kt').read_text(), 'new-module/Untracked.kt')
            self.assertTrue((target/'.strictacode.yml').exists())
            self.assertFalse((target/'build').exists())


class SdkCacheTest(unittest.TestCase):
    def test_sdk_path_is_written_to_user_properties_preserving_resource_limits(self):
        import sdk_cache
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            home = root / 'gradle'
            home.mkdir()
            (home / 'gradle.properties').write_text('org.gradle.jvmargs=-Xmx3g\n')
            target = root / 'SDK metadata'
            sdk_cache.configure(target, home)
            text = (home / 'gradle.properties').read_text()
            self.assertIn('org.gradle.jvmargs=-Xmx3g', text)
            self.assertIn('org.jetbrains.intellij.platform.intellijPlatformCache=' + str(target.resolve() / 'metadata'), text)
            self.assertIn('org.jetbrains.intellij.platform.intellijPlatformIdesCache=' + str(target.resolve() / 'ides'), text)
            self.assertIn('org.jetbrains.intellij.platform.intellijPlatformIdesCacheEnabled=true', text)

    def test_record_rejects_missing_or_empty_cache_instead_of_succeeding_silently(self):
        import sdk_cache
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / 'ide-platform'
            with self.assertRaisesRegex(ValueError, 'not created'):
                sdk_cache.record(root)
            root.mkdir()
            with self.assertRaisesRegex(ValueError, 'empty'):
                sdk_cache.record(root)
            (root / sdk_cache.MARKER).write_text('{}')
            self.assertFalse(sdk_cache.valid(root))
            (root / 'metadata').mkdir()
            (root / 'metadata' / 'sandbox.jar').write_text('not an SDK')
            with self.assertRaisesRegex(ValueError, 'empty'):
                sdk_cache.record(root)
            (root / 'ides' / 'AS').mkdir(parents=True)
            (root / 'ides' / 'AS' / 'product-info.json').write_text('{}')
            with self.assertRaisesRegex(ValueError, 'extracted SDK'):
                sdk_cache.record(root)
            (root / 'ides' / 'AS' / 'sdk.jar').write_bytes(b'correct')
            sdk_cache.record(root)
            self.assertTrue(sdk_cache.valid(root))

    def test_corruption_and_missing_files_are_rejected(self):
        import sdk_cache
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root/'ides').mkdir()
            (root/'ides'/'sdk.jar').write_bytes(b'correct')
            (root/sdk_cache.MARKER).write_text(json.dumps(sdk_cache.contents(root)))
            self.assertTrue(sdk_cache.valid(root))
            (root/'ides'/'sdk.jar').write_bytes(b'corrupted')
            self.assertFalse(sdk_cache.valid(root))
            (root/'ides'/'sdk.jar').unlink()
            self.assertFalse(sdk_cache.valid(root))

    def test_sandbox_changes_do_not_invalidate_the_sdk(self):
        import sdk_cache
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / 'ides' / 'AS').mkdir(parents=True)
            (root / 'ides' / 'AS' / 'product-info.json').write_text('{}')
            (root / 'ides' / 'AS' / 'sdk.jar').write_bytes(b'correct')
            sdk_cache.record(root)
            (root / 'metadata' / 'sandbox').mkdir(parents=True)
            (root / 'metadata' / 'sandbox' / 'plugin.jar').write_bytes(b'new plugin')
            self.assertTrue(sdk_cache.valid(root))
            self.assertTrue(all(key.startswith('ides/') for key in sdk_cache.contents(root)))

    def test_external_sdk_symlinks_are_rejected(self):
        import sdk_cache
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / 'cache'
            (root / 'ides').mkdir(parents=True)
            outside = Path(tmp) / 'external.jar'
            outside.write_bytes(b'outside')
            (root / 'ides' / 'sdk.jar').symlink_to(outside)
            with self.assertRaisesRegex(ValueError, 'External symlink'):
                sdk_cache.record(root)
            (root / 'ides' / 'sdk.jar').unlink()
            (root / 'metadata').mkdir()
            (root / 'metadata' / 'sandbox.jar').write_bytes(b'not cached')
            (root / 'ides' / 'sdk.jar').symlink_to(root / 'metadata' / 'sandbox.jar')
            with self.assertRaisesRegex(ValueError, 'External symlink'):
                sdk_cache.record(root)


class ArchiveTest(unittest.TestCase):
    def test_detects_different_source_or_zip(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            plugin = directory/'plugin.zip'; plugin.write_bytes(b'original')
            (directory/'verification-manifest.json').write_text(json.dumps({
                'source_sha': 'source', 'file': plugin.name, 'sha256': ide_archive.digest(plugin)}))
            self.assertEqual(ide_archive.check(directory, 'source'), plugin.resolve())
            with self.assertRaises(ValueError):
                ide_archive.check(directory, 'other')
            plugin.write_bytes(b'changed')
            with self.assertRaises(ValueError):
                ide_archive.check(directory, 'source')


if __name__ == '__main__':
    unittest.main()


class RuntimePartitionTest(unittest.TestCase):
    def test_automatic_partition_covers_new_nested_and_nonstandard_classes(self):
        from runtime_ci import bucket
        classes = ['com/dsbuilder/' + name + '.class' for name in
                   ['NewScenario', 'NewScenario$Nested', 'FooTest', 'FooTest$Companion', 'Unrelated']]
        groups = [{path for path in classes if bucket(path) == index} for index in range(4)]
        self.assertEqual(set.union(*groups), set(classes))
        self.assertEqual(sum(map(len, groups)), len(classes))
        self.assertEqual(bucket(classes[0]), bucket(classes[1]))
        self.assertEqual(bucket(classes[2]), bucket(classes[3]))
        self.assertEqual(bucket('com/dsbuilder/NewScenario'), bucket(classes[0]))

    def test_inventory_rejects_missing_or_duplicated_class(self):
        from runtime_ci import bucket, validate_inventory
        paths = ['pkg/NewScenario.class', 'pkg/Foo$Nested.class']
        index = bucket(paths[0])
        inventory = dict(index=index, count=4, all=paths,
                         selected=sorted(p for p in paths if bucket(p) == index))
        validate_inventory(inventory, index)
        inventory['selected'] = []
        with self.assertRaises(ValueError):
            validate_inventory(inventory, index)

    def test_main_excludes_only_runtime_when_groups_are_selected(self):
        from run import execute
        candidate = dict(jobs={'backend_runtime': True},
                         tasks={'backend-kt': {'ci': [':ds-service:runtime:build']}})
        with patch('run.subprocess.run') as run:
            execute(candidate, 'backend-kt', 'ci', split_runtime=True)
            argv = run.call_args.args[0]
            self.assertEqual(argv[-2:], ['--exclude-task', ':ds-service:runtime:integrationTest'])
        with patch('run.subprocess.run') as run:
            execute(candidate, 'backend-kt', 'ci')
            self.assertNotIn('--exclude-task', run.call_args.args[0])
        with self.assertRaises(ValueError):
            execute(candidate, 'backend-kt', 'fast', split_runtime=True)

    def test_failed_cancelled_or_skipped_runtime_group_cannot_pass_gate(self):
        for result in ('failure', 'cancelled', 'skipped', 'missing'):
            needs = {'plan': {'result': 'success'}, 'runtime-integration': {'result': result}}
            self.assertTrue(status.validate(needs, {'backend_runtime': True},
                                            {'runtime-integration': 'backend_runtime'}))
