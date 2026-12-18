"""Real input contracts and bounded workflow transport regressions from PR review."""
import contextlib
import io
import json
import os
from pathlib import Path
import runpy
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

import graph
import plan


class ReviewSelectionTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.snapshot = json.loads(graph.SNAPSHOT.read_text())

    def select(self, path):
        return plan.select([path], self.snapshot, validate=False)

    def test_application_markdown_resources_and_deleted_resources_select_consumers(self):
        path = 'backend-kt/ds-service/feature-design-systems/src/main/resources/templates/design.md'
        self.assertTrue((graph.ROOT / path).is_file())
        for candidate in (path, path.replace('design.md', 'deleted-template.md')):
            with self.subTest(path=candidate):
                result = self.select(candidate)
                self.assertIn('backend-kt/ds-service/feature-design-systems', result['selected'])
                self.assertIn('backend-kt/ds-service/runtime', result['selected'])
                self.assertIn(':ds-service:runtime:build', result['tasks']['backend-kt']['ci'])
        self.assertEqual(self.select('backend-kt/DEPLOY.md')['contours'], [])

    def test_markdown_native_resource_keeps_platform_policy(self):
        result = self.select('frontend-kt/core-domain/src/macosX64Main/resources/README.md')
        self.assertIn('native-macos-x64', result['frontend_shards'])
        self.assertNotIn('native-macos-arm64', result['frontend_shards'])
        self.assertTrue(self.select('js/apps/client/public/help.md')['jobs']['client'])

    def test_ide_golden_fixture_selects_both_contract_consumers(self):
        path = 'frontend-kt/plugins/android-studio/src/test/resources/preview/assembler-golden.json'
        self.assertTrue((graph.ROOT / path).is_file())
        result = self.select(path)
        self.assertTrue(result['jobs']['ide'])
        self.assertTrue(result['jobs']['client'])
        self.assertEqual(result['packages'], ['js/apps/client'])

    def test_native_gradient_vectors_select_kotlin_and_client_consumers(self):
        path = 'frontend-kt/feature-theme/src/jvmTest/resources/native-gradient-normalization-vectors.json'
        self.assertTrue((graph.ROOT / path).is_file())
        result = self.select(path)
        self.assertTrue(result['jobs']['client'])
        self.assertIn('js/apps/client', result['packages'])
        self.assertIn('frontend-kt', result['contours'])

    def test_all_oauth_external_inputs_select_jvm_contract_and_transitive_consumers(self):
        paths = ('backend-kt/identity-gateway/keycloak/dsbuilder-realm.json',
                 'backend-kt/identity-gateway/keycloak/studio-plugin-client.json',
                 'backend-kt/identity-gateway/keycloak/figma-plugin-client.json',
                 'backend-kt/identity-gateway/keycloak/themes/dsbuilder/login/theme.properties',
                 'backend-kt/identity-gateway/keycloak/themes/dsbuilder/login/resources/css/dsbuilder.css',
                 'backend-kt/identity-gateway/keycloak/Dockerfile',
                 'backend-kt/identity-gateway/gateway/nginx.local.conf',
                 'backend-kt/identity-gateway/gateway/nginx.prod.conf.template',
                 'backend-kt/docker-compose.local.yml')
        for path in paths:
            with self.subTest(path=path):
                self.assertTrue((graph.ROOT / path).is_file())
                result = self.select(path)
                self.assertIn(':feature-auth:jvmTest', result['tasks']['frontend-kt']['ci'])
                self.assertIn('frontend-kt/cli', result['selected'])


class PlanTransportTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        paths = subprocess.check_output(['git', 'ls-files', 'backend-kt/ds-service'], cwd=graph.ROOT,
                                        text=True).splitlines()
        cls.large = plan.select(paths, json.loads(graph.SNAPSHOT.read_text()), validate=False)
        cls.encoded = json.dumps(cls.large, separators=(',', ':'))

    def test_large_plan_lives_in_file_and_workflow_outputs_are_bounded(self):
        self.assertGreater(len(self.encoded.encode()), 131072)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            paths, full, outputs = (root / name for name in ('paths', 'plan.json', 'outputs'))
            paths.write_text('\n'.join(self.large['paths']))
            result = subprocess.run([sys.executable, str(graph.ROOT/'tools/verification/plan.py'),
                                     '--paths', str(paths), '--output', str(full),
                                     '--github-output', str(outputs)], check=True, capture_output=True, text=True)
            raw = outputs.read_text()
            self.assertLess(len(raw.encode()), 4096)
            values = dict(line.split('=', 1) for line in raw.splitlines())
            self.assertNotIn('plan', values)
            compact = json.loads(values['selection'])
            self.assertEqual(set(compact), {'jobs', 'languages'})
            complete = json.loads(full.read_text())
            self.assertEqual(complete['paths'], self.large['paths'])
            self.assertEqual(compact['jobs'], complete['jobs'])
            self.assertLess(len(result.stdout.encode()), 4096)
            # This is the actual nesting used in final gates, not just selection alone.
            needs = json.dumps({'plan': {'result': 'success', 'outputs': values}})
            self.assertLess(len(needs.encode()), 8192)

    def test_runner_executes_complete_file_plan_without_inline_json(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/'plan.json'; path.write_text(self.encoded)
            with patch.dict(os.environ, {'DSBUILDER_VERIFICATION_PLAN': str(path)}, clear=True), \
                    patch.object(sys, 'argv', ['run.py', '--contour', 'backend-kt', '--mode', 'ci']), \
                    patch.object(subprocess, 'run') as invoke, contextlib.redirect_stdout(io.StringIO()):
                runpy.run_path(str(graph.ROOT/'tools/verification/run.py'), run_name='__main__')
            command = invoke.call_args.args[0]
            self.assertEqual(command[1:1+len(self.large['tasks']['backend-kt']['ci'])],
                             self.large['tasks']['backend-kt']['ci'])

    @unittest.skipUnless(sys.platform.startswith('linux'), 'Linux per-environment-string exec limit')
    def test_linux_exec_rejects_old_inline_plan_but_accepts_file_transport(self):
        with self.assertRaises(OSError) as raised:
            subprocess.run(['/bin/true'], env={'VERIFICATION_PLAN': self.encoded}, check=True)
        self.assertEqual(raised.exception.errno, 7)
        compact = json.dumps(plan.workflow_selection(self.large))
        subprocess.run(['/bin/true'], env={'VERIFICATION_SELECTION': compact,
                       'VERIFICATION_NEEDS': json.dumps({'plan': {'outputs': {'selection': compact}}})}, check=True)


class PlanLoaderTest(unittest.TestCase):
    def test_composite_loader_exports_only_a_path_and_rejects_missing_or_compact_files(self):
        import textwrap
        action = (graph.ROOT/'.github/actions/load-verification-plan/action.yml').read_text()
        script = textwrap.dedent(action.split('      run: |\n', 1)[1])
        with tempfile.TemporaryDirectory(prefix='plan loader ') as tmp:
            root = Path(tmp); directory = root/'verification-plan'; directory.mkdir()
            payload = directory/'verification-plan.json'
            output = root/'github-env'
            for value, expected in ((None, False), ({'jobs': {}, 'languages': []}, False),
                                    ({'version': 1, 'paths': [], 'tasks': {}, 'codeql': {}, 'frontend_shards': {}}, True)):
                with self.subTest(payload=value):
                    if value is not None: payload.write_text(json.dumps(value))
                    result = subprocess.run(['bash', '-e', '-o', 'pipefail', '-c', script],
                                            env=dict(os.environ, RUNNER_TEMP=tmp, GITHUB_ENV=str(output)),
                                            capture_output=True, text=True)
                    self.assertEqual(result.returncode == 0, expected)
                    if not expected: self.assertFalse(output.exists())
            self.assertEqual(output.read_text(), 'DSBUILDER_VERIFICATION_PLAN='+str(payload)+'\n')

    def test_no_workflow_exports_full_plan_and_all_file_consumers_load_artifact(self):
        workflow = (graph.ROOT/'.github/workflows/verification-plan.yml').read_text()
        self.assertNotIn('steps.select.outputs.plan', workflow)
        self.assertIn('steps.select.outputs.selection', workflow)
        self.assertIn('verification-plan.json', workflow)
        for path in (graph.ROOT/'.github/workflows').glob('*.yml'):
            self.assertNotIn('needs.plan.outputs.plan', path.read_text(), str(path))
        for name, count in [('validate-backend-kt.yml', 1), ('validate-frontend-kt.yml', 1),
                            ('codeql.yml', 2), ('verification-process.yml', 1)]:
            with self.subTest(workflow=name):
                text = (graph.ROOT/'.github/workflows'/name).read_text()
                self.assertEqual(text.count('uses: ./.github/actions/load-verification-plan'), count)
