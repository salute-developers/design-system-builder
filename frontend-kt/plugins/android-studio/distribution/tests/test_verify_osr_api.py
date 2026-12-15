import importlib.util
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import zipfile

SPEC = importlib.util.spec_from_file_location('osr_api', Path(__file__).parents[1] / 'verify_osr_api.py')
api = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(api)


class OsrApiTests(unittest.TestCase):
    def test_selects_legacy_before_current_and_supports_app_layout(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            lib = root / 'Contents/lib'
            lib.mkdir(parents=True)
            with zipfile.ZipFile(lib / 'platform.jar', 'w') as archive:
                for name in (api.CURRENT, api.LEGACY):
                    archive.writestr(name.replace('.', '/') + '.class', b'fixture')
            self.assertEqual(api.LEGACY, api.factory(root)[0])

    def test_new_factory_requires_static_method_and_exact_context_signature(self):
        with patch.object(api, 'factory', return_value=(api.CURRENT, Path('/fixture/platform.jar'))):
            valid = 'static org.cef.browser.CefBrowser createOsrBrowser(...);\n  descriptor: ' + api.DESCRIPTOR
            for output, accepted in ((valid, True), (valid.replace('static ', ''), False),
                                     (valid.replace('Lorg/cef/browser/CefRequestContext;', ''), False)):
                with self.subTest(output=output), patch.object(api.subprocess, 'run',
                        return_value=subprocess.CompletedProcess([], 0, output, '')):
                    if accepted:
                        api.check(Path('/ide'), Path('/jdk/bin/javap'))
                    else:
                        with self.assertRaisesRegex(ValueError, 'Unsupported OSR'):
                            api.check(Path('/ide'), Path('/jdk/bin/javap'))

    def test_missing_factory_fails_closed(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / 'lib').mkdir()
            with self.assertRaisesRegex(ValueError, 'neither supported'):
                api.factory(root)
