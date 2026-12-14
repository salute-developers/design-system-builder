#!/usr/bin/env python3
"""Require all runtime inventories and disjoint, successful JUnit reports."""
import argparse
import json
from pathlib import Path
import xml.etree.ElementTree as ET

from runtime_ci import COUNT, bucket, validate_inventory


def verify(directory):
    groups, tests, whole, assigned = set(), set(), None, set()
    expected = None
    for artifact in sorted(directory.iterdir()):
        if not artifact.is_dir():
            continue
        manifests = list(artifact.rglob('runtime-shard-*.json'))
        if len(manifests) != 1:
            raise ValueError('Expected exactly one runtime inventory in ' + str(artifact))
        discoveries = list(artifact.rglob('runtime-expected-tests.json'))
        if len(discoveries) != 1:
            raise ValueError('Expected exactly one runtime JUnit discovery in ' + str(artifact))
        discovered = json.loads(discoveries[0].read_text())
        if not isinstance(discovered, list) or not discovered or any(
                not isinstance(test, str) or '#' not in test for test in discovered):
            raise ValueError('Invalid runtime JUnit discovery')
        if len(discovered) != len(set(discovered)):
            raise ValueError('Duplicate runtime JUnit discovery')
        if expected is not None and expected != set(discovered):
            raise ValueError('Runtime groups discovered different test sets')
        expected = set(discovered)
        inventory = json.loads(manifests[0].read_text())
        index = inventory['index']
        validate_inventory(inventory, index)
        if index in groups:
            raise ValueError('Duplicate runtime group')
        groups.add(index)
        candidates = set(inventory['all'])
        if whole is not None and whole != candidates:
            raise ValueError('Runtime groups compiled different class sets')
        whole = candidates
        selected = set(inventory['selected'])
        if assigned.intersection(selected):
            raise ValueError('Overlapping runtime class candidates')
        assigned.update(selected)
        cases = []
        for path in artifact.rglob('TEST-*.xml'):
            suite = ET.parse(path).getroot()
            if any(int(suite.get(key, 0)) for key in ('failures', 'errors', 'skipped')):
                raise ValueError('Failed or skipped runtime tests in ' + str(path))
            for case in suite.findall('testcase'):
                name = case.get('classname', '')
                identity = name + '#' + case.get('name', '')
                if bucket(name.replace('.', '/')) != index:
                    raise ValueError('Test executed in the wrong runtime group: ' + identity)
                if identity in tests:
                    raise ValueError('Duplicate runtime test: ' + identity)
                tests.add(identity)
                cases.append(identity)
        if not cases:
            raise ValueError('Runtime group has no test results')
    if groups != set(range(COUNT)) or whole is None or assigned != whole:
        raise ValueError('Incomplete runtime class partition')
    if tests != expected:
        missing, extra = sorted(expected - tests), sorted(tests - expected)
        raise ValueError(f'Runtime JUnit coverage mismatch: missing={missing}, unexpected={extra}')
    return sorted(tests)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('directory', type=Path)
    args = parser.parse_args()
    print(f'PASS: {len(verify(args.directory))} unique runtime test results, all four groups complete')
