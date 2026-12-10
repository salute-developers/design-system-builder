#!/usr/bin/env python3
"""Exercise a real downstream failure using a diff containing only its dependency.

The temporary test is outside the simulated diff and is always removed. This is
an explicit infrastructure acceptance command, not part of ordinary FAST.
"""
import json
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET
from graph import ROOT, SNAPSHOT
from plan import select

probe = ROOT / 'backend-kt/app/src/test/kotlin/com/dsbuilder/app/VerificationSelectionProbeTest.kt'
if probe.exists():
    raise SystemExit('Refusing to overwrite an existing probe')
plan = select(['backend-kt/authorization-core/src/main/kotlin/DependencyChanged.kt'],
              json.loads(SNAPSHOT.read_text()))
if ':app:test' not in plan['tasks']['backend-kt']['fast']:
    raise SystemExit('Planner omitted the transitively affected app:test')
probe.parent.mkdir(parents=True, exist_ok=True)
try:
    probe.write_text('''package com.dsbuilder.app

import kotlin.test.Test
import kotlin.test.assertTrue

class VerificationSelectionProbeTest {
    @Test
    fun dependencyFailureIsNotSkipped() { assertTrue(false, "injected downstream failure") }
}
''')
    report = ROOT / 'backend-kt/app/build/test-results/test/TEST-com.dsbuilder.app.VerificationSelectionProbeTest.xml'
    report.unlink(missing_ok=True)
    result = subprocess.run(['./gradlew', ':app:test', '--tests', '*VerificationSelectionProbeTest'], cwd=ROOT / 'backend-kt')
    report = ROOT / 'backend-kt/app/build/test-results/test/TEST-com.dsbuilder.app.VerificationSelectionProbeTest.xml'
    if result.returncode == 0 or not report.exists():
        raise SystemExit('Expected the downstream test to actually execute and fail')
    suite = ET.parse(report).getroot()
    failure = suite.find('testcase/failure')
    if suite.get('failures') != '1' or failure is None or 'injected downstream failure' not in (failure.text or ''):
        raise SystemExit('Expected a real downstream assertion failure in a fresh report')
    print('PASS: dependency-only plan executed the failing transitive consumer test')
finally:
    probe.unlink(missing_ok=True)
