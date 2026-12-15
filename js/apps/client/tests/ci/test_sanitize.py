import base64
import io
import json
from pathlib import Path
import tempfile
import unittest
import zipfile

from sanitize import sanitize


class SanitizeTest(unittest.TestCase):
    def test_trace_html_and_nested_resources_keep_structure_without_credentials(self):
        secret = 'sentinel-access-secret'
        data = {
            'type': 'context-options',
            'storageState': {'cookies': [{'name': 'session', 'value': secret}],
                             'origins': [{'localStorage': [
                                 {'name': prefix + field, 'value': secret}
                                 for prefix in ('auth.', 'auth.dsb.prod.')
                                 for field in ('access_token', 'refresh_token')
                             ]}]},
            'request': {'headers': [{'name': 'Authorization', 'value': secret}]},
            'access_token': secret,
        }
        resource = json.dumps({'refresh_token': secret}).encode()
        archive = io.BytesIO()
        with zipfile.ZipFile(archive, 'w') as output:
            output.writestr('0-trace.trace', json.dumps(data) + '\n' + json.dumps(data) + '\n')
            output.writestr('resources/unchanged-resource-name.json', resource)
            output.writestr('resources/screenshot.png', b'\x89PNG\xff\x00')
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary) / 'raw'
            root.mkdir()
            safe = Path(temporary) / 'safe'
            (root / 'html').mkdir()
            (root / 'test-results').mkdir()
            (root / 'test-results/trace.zip').write_bytes(archive.getvalue())
            (root / 'html/index.html').write_text('<script>window.playwrightReportBase64="data:application/zip;base64,' +
                base64.b64encode(archive.getvalue()).decode() + '";</script>', encoding='utf-8')
            sanitize(root, safe)
            sanitize(root, safe)  # Повторная независимая очистка допустима.
            with zipfile.ZipFile(safe / 'test-results/trace.zip') as cleaned:
                self.assertEqual(set(cleaned.namelist()), {'0-trace.trace', 'resources/unchanged-resource-name.json', 'resources/screenshot.png'})
                self.assertNotIn(secret, cleaned.read('0-trace.trace').decode())
                self.assertNotIn(secret, cleaned.read('resources/unchanged-resource-name.json').decode())
                self.assertEqual(cleaned.read('resources/screenshot.png'), b'\x89PNG\xff\x00')
            inline = (safe / 'html/index.html').read_text().split('base64,')[1].split('"')[0]
            with zipfile.ZipFile(io.BytesIO(base64.b64decode(inline))) as cleaned:
                self.assertNotIn(secret, cleaned.read('0-trace.trace').decode())
                self.assertNotIn(secret, cleaned.read('resources/unchanged-resource-name.json').decode())

    def test_viewer_code_is_preserved_but_attachments_are_redacted(self):
        code = 'const password=value=>value; const access_token={type:"text"};'
        with tempfile.TemporaryDirectory() as temporary:
            root, safe = Path(temporary) / 'raw', Path(temporary) / 'safe'
            for name in ('html', 'html/trace/assets', 'html/data'):
                (root / name).mkdir(parents=True, exist_ok=True)
            (root / 'html/index.html').write_text('<script>' + code + '</script>')
            (root / 'html/trace/assets/viewer.js').write_text(code)
            (root / 'html/data/attachment.js').write_text('password=sentinel-secret')
            sanitize(root, safe)
            self.assertEqual((safe / 'html/index.html').read_text(), '<script>' + code + '</script>')
            self.assertEqual((safe / 'html/trace/assets/viewer.js').read_text(), code)
            self.assertNotIn('sentinel-secret', (safe / 'html/data/attachment.js').read_text())

    def test_unreadable_archive_is_not_uploaded(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary) / 'raw'
            root.mkdir()
            safe = Path(temporary) / 'safe'
            (root / 'html').mkdir()
            (root / 'html/trace.zip').write_bytes(b'PK\x03\x04broken archive')
            (root / 'product-report.json').write_text('{}')
            with self.assertRaises(zipfile.BadZipFile):
                sanitize(root, safe)
            self.assertTrue((root / 'html').exists())
            self.assertFalse(safe.exists())


if __name__ == '__main__':
    unittest.main()
