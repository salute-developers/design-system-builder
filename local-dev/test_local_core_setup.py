"""Полная установка с подменой Docker, шлюза и JVM CLI."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


class CoreSetupTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        for script in ('setup-local.sh', 'publish-preview-plugin.sh'):
            shutil.copy2(Path(__file__).resolve().parents[1] / script, self.root / script)
        for platform in ('compose', 'web'):
            archive = self.root / f'local-dev/{platform}-preview/preview-{platform}-plugin.zip'
            archive.parent.mkdir(parents=True)
            archive.touch()
        self.stub('docker', """
case "$*" in
    *"down -v"*) echo reset >> events ;;
    *"config --format json"*)
        if [ -f .env ]; then . ./.env; fi
        printf '{"services":{"backend":{"environment":{"DS_COMPOSE_SEED_CORE_CHANNEL":"%s","DS_WEB_SEED_CORE_CHANNEL":"stable"}}}}' "${DS_COMPOSE_SEED_CORE_CHANNEL:-dev}" ;;
    *printenv*COMPOSE*) echo dev ;;
    *printenv*WEB*) echo stable ;;
    *"up -d --build client") echo client >> events ;;
esac""")
        self.stub('backend-kt/start-local.sh', 'exit 0')
        self.stub('backend-kt/bootstrap-base.sh', """
if [ "$1" = --import-core-request ]; then
    test "$DSBUILDER_REQUIRED_CORE_LIBRARY" = uikit-compose || exit 3
    step=compose
else
    test "$DSBUILDER_WEB_CORE_CHANNEL" = stable || exit 3
    test "$DSBUILDER_REQUIRED_CORE_LIBRARY" = plasma-new-hope || exit 3
    step=web
fi
echo "$step" >> events
if [ "$FAIL" = "$step" ]; then exit 4; fi""")
        self.stub('cli', """
case "$*" in
    *--print-core-import-request*) echo '{}' ;;
    *) echo publish >> events; exit 5 ;;
esac""")

    def stub(self, name, body):
        path = self.root / name
        path.parent.mkdir(exist_ok=True)
        path.write_text('#!/bin/sh\n' + body + '\n')
        path.chmod(0o755)

    def launch(self, *args, fail='', **settings):
        env = dict(PATH=str(self.root) + os.pathsep + os.environ['PATH'],
                   DSBUILDER_CLI=str(self.root / 'cli'), FAIL=fail, **settings)
        (self.root / 'events').unlink(missing_ok=True)
        result = subprocess.run(['bash', 'setup-local.sh', '--skip-icons', '--skip-design-system', *args],
                                cwd=self.root, env=env, text=True, capture_output=True)
        events = self.root / 'events'
        return result, events.read_text().splitlines() if events.exists() else []

    def test_skip_only_disables_publication(self):
        result, events = self.launch('--skip-plugin')
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(['web', 'compose', 'client'], events)

    def test_backend_project_and_command_follow_local_environment(self):
        gateway = self.root / 'backend-kt/identity-gateway'
        gateway.mkdir()
        (gateway / '.env.local').write_text(
            "COMPOSE_CMD='docker compose -p isolated'\nCOMPOSE_PROJECT_NAME=isolated\n"
            "DS_COMPOSE_SEED_CORE_CHANNEL=stable\n")
        with (self.root / 'docker').open('a') as docker:
            docker.write("""
case "$*" in
    *printenv*) test "$COMPOSE_PROJECT_NAME" = isolated && test "$3" = isolated || exit 6 ;;
esac
""")
        result, events = self.launch('--skip-plugin')
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(['web', 'compose', 'client'], events)
        result, _ = self.launch('--plugin-zip', 'missing.zip')
        self.assertNotEqual(0, result.returncode)
        self.assertIn('Compose Core archive (stable)', result.stderr)

    def test_import_failure_stops_before_client(self):
        for step in ('web', 'compose'):
            with self.subTest(step=step):
                result, events = self.launch(fail=step)
                self.assertNotEqual(0, result.returncode)
                self.assertIn(step, events)
                self.assertNotIn('client', events)
                self.assertNotIn('Local setup is ready', result.stdout)

    def test_missing_archive_is_fatal_even_without_preview(self):
        (self.root / 'backend-kt/.env').write_text('DS_COMPOSE_SEED_CORE_CHANNEL=stable')
        result, events = self.launch('--reset', '--skip-plugin', '--plugin-zip', 'missing.zip')
        self.assertNotEqual(0, result.returncode)
        self.assertIn('missing.zip', result.stderr)
        self.assertIn('Compose Core archive (stable)', result.stderr)
        self.assertNotIn('reset', events)
        self.assertNotIn('client', events)

    def test_missing_web_metadata_stops_before_reset(self):
        result, events = self.launch('--reset', DSBUILDER_WEB_API_META='missing.json',
                                     DSBUILDER_WEB_CORE_VERSION='1')
        self.assertNotEqual(0, result.returncode)
        self.assertIn('Web Core metadata (stable)', result.stderr)
        self.assertIn('missing.json', result.stderr)
        self.assertEqual([], events)

    def test_wrong_web_library_stops_before_reset(self):
        result, events = self.launch('--reset', DSBUILDER_WEB_CORE_LIBRARY='other')
        self.assertNotEqual(0, result.returncode)
        self.assertIn('DSBUILDER_WEB_CORE_LIBRARY', result.stderr)
        self.assertIn('plasma-new-hope', result.stderr)
        self.assertEqual([], events)

    def test_download_error_reports_source_without_credentials(self):
        self.stub('curl', 'echo "$*" >&2; printf 404; exit 22')
        url = 'https://user:secret@example.test/web.zip?token=private[abc'
        result, events = self.launch('--reset', '--web-plugin-zip', url)
        self.assertNotEqual(0, result.returncode)
        self.assertIn('download failed', result.stderr)
        self.assertIn('curl 22, HTTP 404', result.stderr)
        self.assertIn('example.test/web.zip', result.stderr)
        self.assertNotIn('secret', result.stderr)
        self.assertNotIn('private', result.stderr)
        self.assertEqual([], events)

    def test_bundled_preview_failure_is_optional(self):
        result, events = self.launch()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(['web', 'compose', 'client', 'publish', 'publish'], events)
        self.assertIn('could not be published', result.stdout)
