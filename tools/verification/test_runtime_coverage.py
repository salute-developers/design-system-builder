import json
from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET

from runtime_ci import bucket
from runtime_coverage import verify


class RuntimeCoverageTest(unittest.TestCase):
    def fixture(self, root):
        names = {}
        for number in range(100):
            name = 'example.NewScenario' + str(number)
            names.setdefault(bucket(name.replace('.', '/')), name)
        self.assertEqual(len(names), 4)
        paths = sorted(name.replace('.', '/') + '.class' for name in names.values())
        for index, name in names.items():
            group = root / str(index)
            group.mkdir()
            (group / f'runtime-shard-{index}.json').write_text(json.dumps({
                'index': index, 'count': 4, 'all': paths,
                'selected': sorted(path for path in paths if bucket(path) == index),
            }))
            (group / 'runtime-expected-tests.json').write_text(json.dumps(
                sorted(value + '#works' for value in names.values())))
            suite = ET.Element('testsuite', tests='1', failures='0', errors='0', skipped='0')
            ET.SubElement(suite, 'testcase', classname=name, name='works')
            ET.ElementTree(suite).write(group / 'TEST-scenario.xml')
        return names

    def test_complete_partition_passes_and_missing_group_fails(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            self.fixture(root)
            self.assertEqual(len(verify(root)), 4)
            (root / '0' / 'runtime-shard-0.json').unlink()
            with self.assertRaisesRegex(ValueError, 'exactly one'):
                verify(root)

    def test_duplicate_test_cannot_hide_behind_complete_candidate_manifest(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            self.fixture(root)
            xml = root / '0' / 'TEST-scenario.xml'
            (root / '0' / 'TEST-duplicate.xml').write_bytes(xml.read_bytes())
            with self.assertRaisesRegex(ValueError, 'Duplicate runtime test'):
                verify(root)

    def test_skipped_test_fails_even_with_all_groups_present(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            self.fixture(root)
            xml = root / '0' / 'TEST-scenario.xml'
            suite = ET.parse(xml)
            suite.getroot().set('skipped', '1')
            suite.write(xml)
            with self.assertRaisesRegex(ValueError, 'Failed or skipped'):
                verify(root)

    def test_missing_entire_junit_class_fails_despite_complete_bytecode_partition(self):
        self.assert_missing('example.NewUndiscoveredTest#works')

    def test_missing_method_fails_despite_class_execution(self):
        self.assert_missing(None)

    def assert_missing(self, identity):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            names = self.fixture(root)
            identity = identity or names[0] + '#second method'
            for group in root.iterdir():
                discovery = group / 'runtime-expected-tests.json'
                discovery.write_text(json.dumps(json.loads(discovery.read_text()) + [identity]))
            with self.assertRaisesRegex(ValueError, 'coverage mismatch: missing='):
                verify(root)

    def test_helper_classes_do_not_require_xml_results(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            self.fixture(root)
            for group in root.iterdir():
                manifest = next(group.glob('runtime-shard-*.json'))
                data = json.loads(manifest.read_text())
                data['all'] = sorted(data['all'] + ['example/FixtureHelper.class'])
                data['selected'] = sorted(path for path in data['all'] if bucket(path) == data['index'])
                manifest.write_text(json.dumps(data))
            self.assertEqual(len(verify(root)), 4)

    def test_missing_or_different_discovery_fails(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            self.fixture(root)
            path = root / '0/runtime-expected-tests.json'
            path.write_text(json.dumps(['example.Other#test']))
            with self.assertRaisesRegex(ValueError, 'different test sets'):
                verify(root)
            path.unlink()
            with self.assertRaisesRegex(ValueError, 'exactly one runtime JUnit discovery'):
                verify(root)
