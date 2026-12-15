"""Поведенческие проверки локальной подготовки без внешней инфраструктуры."""
import json
import os
import pathlib
import shutil
import subprocess
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]


class InfrastructureTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.directory = pathlib.Path(self.temp.name)
        self.bin = self.directory / 'bin'
        self.bin.mkdir()
        self.state_path = self.directory / 'http.json'
        self.env = dict(os.environ, PATH=str(self.bin) + os.pathsep + os.environ['PATH'],
                        FAKE_HTTP_STATE=str(self.state_path), E2E_GATEWAY_URL='http://isolated.test')
        self.executable('curl', (ROOT / 'e2e/tests/fake_curl.py').read_text())

    def executable(self, name, content):
        path = self.bin / name
        path.write_text(content)
        path.chmod(0o755)
        return path

    def shell(self, source, script, **env):
        return subprocess.run(['bash', '-euo', 'pipefail', '-c',
                               'log() { :; }; source "$1"; ' + script, 'test', str(ROOT / source)],
                              env=dict(self.env, **env), text=True, capture_output=True)

    def state(self):
        return json.loads(self.state_path.read_text())

    def test_selects_jdk17_over_incompatible_java_home(self):
        homes = []
        for version in [17, 21]:
            home = self.directory / ('jdk' + str(version))
            (home / 'bin').mkdir(parents=True)
            java = home / 'bin/java'
            java.write_text('#!/bin/sh\necho \'openjdk version "' + str(version) + '.0.1"\' >&2\n')
            java.chmod(0o755)
            homes.append(home)
        result = self.shell('backend-kt/scripts/local-java.sh', 'ensure_jdk_17; printf "%s" "$JAVA_HOME"',
                            DSBUILDER_JAVA_HOME=str(homes[0]), JAVA_HOME=str(homes[1]))
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(str(homes[0]), result.stdout)

    def test_missing_jdk17_fails_with_actionable_error(self):
        # Исключаем реальные системные установки из модели отсутствующей JDK.
        result = self.shell('backend-kt/scripts/local-java.sh',
                            'activate_jdk_17() { return 1; }; java_major_version() { echo 21; }; ensure_jdk_17',
                            DSBUILDER_JAVA_HOME='', JAVA_HOME='', HOME=str(self.directory))
        self.assertNotEqual(0, result.returncode)
        self.assertIn('JDK 17 is required', result.stderr)
        self.assertIn('DSBUILDER_JAVA_HOME=', result.stderr)

    def test_lookup_bootstrap_is_idempotent_and_preserves_secret(self):
        result = self.shell('backend-kt/scripts/local-keycloak.sh',
                            'bootstrap_projects_lookup_client http://isolated.test; '
                            'bootstrap_projects_lookup_client http://isolated.test',
                            PROJECTS_IDENTITY_KEYCLOAK_CLIENT_SECRET='secret"with&characters')
        self.assertEqual(0, result.returncode, result.stderr)
        state = self.state()
        self.assertEqual(1, state['creates'])
        self.assertEqual(1, state['updates'])
        self.assertEqual('secret"with&characters', state['client']['secret'])
        self.assertFalse(state['client']['publicClient'])
        self.assertTrue(state['client']['serviceAccountsEnabled'])
        self.assertEqual({'query-users', 'view-users', 'view-clients'}, {r['name'] for r in state['roles']})

    def test_failed_lookup_bootstrap_returns_control_to_caller(self):
        result = self.shell('backend-kt/scripts/local-keycloak.sh',
                            'if bootstrap_projects_lookup_client http://isolated.test; '
                            'then exit 99; else printf "handled"; fi', FAKE_TOKEN_FAILURE='1')
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual('handled', result.stdout)
        self.assertIn('Failed to obtain Keycloak admin token', result.stderr)
        self.assertNotIn('client', self.state())

    def test_verification_runner_reports_missing_ruby_before_running_tests(self):
        self.executable('python3', '#!/bin/sh\necho "tests should not run" >&2; exit 99\n')
        result = subprocess.run(['/bin/bash', str(ROOT / 'e2e/tests/run.sh')],
                                env=dict(self.env, PATH=str(self.bin)), text=True, capture_output=True)
        self.assertEqual(1, result.returncode)
        self.assertIn("requires 'ruby' in PATH", result.stderr)
        self.assertNotIn('tests should not run', result.stderr)

    def test_web_core_import_does_not_create_project(self):
        result = subprocess.run(['bash', str(ROOT / 'backend-kt/bootstrap-base.sh'), '--import-web-core'],
                                env=dict(self.env, DSBUILDER_GATEWAY_URL='http://isolated.test'),
                                text=True, capture_output=True)
        self.assertEqual(0, result.returncode, result.stderr)
        state = self.state()
        self.assertIn('import', state)
        self.assertFalse(any(r['path'] == '/api/projects' for r in state['requests']))

    def test_isolated_runner_prepares_all_dependencies_before_seed_and_scenario(self):
        fixture = self.directory / 'repository'
        files = ['e2e/isolated-documentation.sh', 'e2e/lib/common.sh',
                 'backend-kt/scripts/local-java.sh', 'backend-kt/scripts/local-keycloak.sh']
        for name in files:
            target = fixture / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, target)
        def executable_at(name, content):
            target = fixture / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(content)
            target.chmod(0o755)
        executable_at('backend-kt/gradlew', '#!/bin/sh\n'
                      'mkdir -p "$(dirname "$0")/app/build/libs"\n'
                      'touch "$(dirname "$0")/app/build/libs/backend-all.jar"\n')
        executable_at('backend-kt/bootstrap-base.sh', '#!/usr/bin/env python3\n'
                      'import json,os,sys\n'
                      'p=os.environ["FAKE_HTTP_STATE"]; s=json.load(open(p))\n'
                      'assert s["client"]["serviceAccountsEnabled"] and len(s["roles"]) == 3\n'
                      's.setdefault("cores",[]).append(sys.argv[1]); json.dump(s,open(p,"w"))\n')
        executable_at('e2e/seed/common.sh', '#!/usr/bin/env python3\n'
                      'import json,os\n'
                      'p=os.environ["FAKE_HTTP_STATE"]; s=json.load(open(p))\n'
                      'assert s["cores"] == ["--import-core-request","--import-web-core"]\n'
                      's["seeded"]=True; json.dump(s,open(p,"w"))\n')
        executable_at('e2e/scenarios/documentation-publication-lifecycle.sh', '#!/usr/bin/env python3\n'
                      'import json,os\n'
                      'assert json.load(open(os.environ["FAKE_HTTP_STATE"]))["seeded"]\n')
        self.executable('docker', '#!/usr/bin/env python3\n'
                        'import os,sys\n'
                        'a=sys.argv[1:]\n'
                        'if a[0] == "context": print("unix:///test.sock")\n'
                        'elif a[0] == "compose":\n'
                        ' assert os.environ["COMPOSE_PROJECT_NAME"].startswith("dsb-docs-")\n'
                        ' if "up" in a: assert a[a.index("--wait-timeout")+1] == "900"\n')
        java_home = self.directory / 'isolated-jdk17'
        (java_home / 'bin').mkdir(parents=True)
        java = java_home / 'bin/java'
        java.write_text('#!/bin/sh\necho \'openjdk version "17.0.1"\' >&2\n')
        java.chmod(0o755)
        artifacts = self.directory / 'artifacts'
        artifacts.mkdir()
        result = subprocess.run(['bash', str(fixture / 'e2e/isolated-documentation.sh')],
                                env=dict(self.env, E2E_ROOT=str(fixture / 'e2e'),
                                         E2E_ARTIFACTS_DIR=str(artifacts), FAKE_ISOLATED_PORT='1',
                                         DSBUILDER_JAVA_HOME=str(java_home)),
                                text=True, capture_output=True)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertTrue(self.state()['seeded'])
        self.assertTrue(self.state()['base'].startswith('localhost:'))

    def test_next_request_fetches_fresh_token_after_old_token_is_invalidated(self):
        # Изменение счётчика моделирует истечение ранее выданного токена между фазами.
        script = ('e2e_authenticated_http_status "$2/first.json" user http://isolated.test/protected; '
                  'python3 -c \'import json,os; p=os.environ["FAKE_HTTP_STATE"]; '
                  's=json.load(open(p)); s["tokens"] += 100; json.dump(s,open(p,"w"))\'; '
                  'e2e_authenticated_http_status "$2/second.json" user http://isolated.test/protected')
        result = subprocess.run(['bash', '-euo', 'pipefail', '-c',
                                 'source "$1"; ' + script, 'test', str(ROOT / 'e2e/lib/common.sh'), str(self.directory)],
                                env=self.env, text=True, capture_output=True)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual('200200', result.stdout)
        self.assertEqual(2, self.state()['protected_calls'])

    def test_unauthorized_write_is_not_retried(self):
        result = self.shell('e2e/lib/common.sh',
                            'e2e_authenticated_http_status "' + str(self.directory / 'response.json') +
                            '" user --request POST http://isolated.test/protected', FAKE_API_STATUS='401')
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual('401', result.stdout)
        self.assertEqual(1, self.state()['protected_calls'])
        self.assertEqual(1, self.state()['tokens'])

    def test_failed_authentication_does_not_send_api_write(self):
        result = self.shell('e2e/lib/common.sh',
                            'e2e_authenticated_curl user --request POST http://isolated.test/protected',
                            FAKE_TOKEN_FAILURE='1')
        self.assertNotEqual(0, result.returncode)
        self.assertFalse(any(r['path'] == '/protected' for r in self.state()['requests']))


if __name__ == '__main__':
    unittest.main()
