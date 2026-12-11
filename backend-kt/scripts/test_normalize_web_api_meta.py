import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from normalize_web_api_meta import normalize


class BootstrapMetadataTest(unittest.TestCase):
    def test_conflicting_type_is_rejected_before_emitting_partial_release(self):
        source = [{'componentName': 'Button', 'params': [
            {'id': 'fill', 'type': 'color', 'paramName': 'fill'},
            {'id': 'fill', 'type': 'typography', 'paramName': 'fill'},
        ]}]
        with self.assertRaisesRegex(ValueError, 'Conflicting property types'):
            normalize(source)
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'meta.json'
            path.write_text(json.dumps(source))
            result = self.run_script(path)
            self.assertNotEqual(0, result.returncode)
            self.assertEqual('', result.stdout)

    def test_enum_parameter_carries_values_and_default_value(self):
        [component] = normalize([{'componentName': 'TextField', 'params': [
            {'id': 'labelPlacement', 'type': 'enum', 'paramName': 'labelPlacement',
             'values': ['none', 'outer', 'inner'], 'default': 'outer'},
            {'id': 'height', 'type': 'dimension', 'paramName': 'height'},
        ]}])
        properties = {prop['name']: prop for prop in component['properties']}
        self.assertEqual(['none', 'outer', 'inner'], properties['labelPlacement']['values'])
        self.assertEqual('outer', properties['labelPlacement']['defaultValue'])
        self.assertNotIn('values', properties['height'])
        self.assertNotIn('defaultValue', properties['height'])

    def test_core_props_are_carried_only_when_the_meta_has_them(self):
        progress, portal = normalize([
            {'componentName': 'Progress', 'params': [], 'coreProps': [
                {'name': 'labelPlacement', 'kind': 'literals', 'values': ['top', 'left', 'none']},
                {'name': 'title', 'kind': 'other'},
            ]},
            {'componentName': 'Portal', 'params': []},
        ])
        self.assertEqual(
            [{'name': 'labelPlacement', 'kind': 'literals', 'values': ['top', 'left', 'none']},
             {'name': 'title', 'kind': 'other'}],
            progress['coreProps'],
        )
        self.assertNotIn('coreProps', portal)

    def test_repeats_with_conflicting_core_props_are_rejected_in_any_order(self):
        string = {'componentName': 'Progress', 'params': [], 'coreProps': [{'name': 'title', 'kind': 'string'}]}
        other = {'componentName': 'Progress', 'params': [], 'coreProps': [{'name': 'title', 'kind': 'other'}]}
        bare = {'componentName': 'Progress', 'params': []}
        empty = {'componentName': 'Progress', 'params': [], 'coreProps': []}
        for first, second in [(string, other), (other, string), (bare, empty), (empty, bare), (string, bare)]:
            with self.subTest(first=first, second=second), \
                    self.assertRaisesRegex(ValueError, 'Conflicting coreProps for Progress'):
                normalize([first, second])

    def test_repeats_with_equal_core_props_in_another_order_are_merged(self):
        title = {'name': 'title', 'kind': 'other'}
        placement = {'name': 'labelPlacement', 'kind': 'literals', 'values': ['top', 'none']}
        result = normalize([
            {'componentName': 'Progress', 'params': [], 'coreProps': [title, placement]},
            {'componentName': 'Progress', 'params': [], 'coreProps': [placement, title]},
        ])
        self.assertEqual([title, placement], result[0]['coreProps'])

    def test_missing_and_null_values_are_the_same_description(self):
        bare = {'componentName': 'Progress', 'params': [], 'coreProps': [{'name': 'title', 'kind': 'other'}]}
        null = {'componentName': 'Progress', 'params': [],
                'coreProps': [{'name': 'title', 'kind': 'other', 'values': None}]}
        self.assertEqual([{'name': 'title', 'kind': 'other'}], normalize([bare, null])[0]['coreProps'])
        with self.assertRaisesRegex(ValueError, 'coreProps of Progress must be an array'):
            normalize([{'componentName': 'Progress', 'params': [], 'coreProps': {}}])

    def test_empty_valid_array_keeps_exact_source_bytes_and_empty_projection(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'meta.json'
            path.write_text('[]')
            result = self.run_script(path)
            self.assertEqual(0, result.returncode, result.stderr)
            body = json.loads(result.stdout)
            self.assertEqual([], body['components'])
            self.assertEqual('W10=', body['sourceMetaBase64'])

    def test_nonempty_invalid_or_wrong_platform_input_cannot_claim_an_empty_release(self):
        for source in [[{}], [{'componentName': ''}], [{'componentName': 'Button', 'params': [
            {'id': 'fill', 'type': 'color'}]}]]:
            with self.subTest(source=source), self.assertRaises(ValueError):
                normalize(source)

    def run_script(self, path):
        return subprocess.run(['python3', str(Path(__file__).with_name('normalize_web_api_meta.py')), str(path),
                               '--library-id', 'web-core', '--core-version', 'A', '--channel', 'stable'],
                              capture_output=True, text=True)


if __name__ == '__main__':
    unittest.main()
