#!/usr/bin/env python3
"""Run the moved DB tests in an explicitly observed JUnit suite order."""
import argparse
import json
from pathlib import Path
import random
import subprocess
import tempfile
from graph import ROOT

CLASSES = ['ColorTokenHttpPostgresIntegrationTest', 'CoreChannelMigrationPostgresIntegrationTest',
           'AppearanceDefaultMigrationPostgresIntegrationTest', 'VariationAxesMigrationPostgresIntegrationTest',
           'WebGenerationPostgresIntegrationTest', 'ResolvedRevisionIntegrityPostgresIntegrationTest',
           'ColorTokenValueKindMigrationPostgresIntegrationTest', 'IsolatedPostgresDatabaseTest']
SOURCE = ROOT/'backend-kt/ds-service/runtime/src/test/kotlin/com/dsbuilder/ds/app/MigrationOrderAcceptanceTest.kt'


def run(order, output, project_root=ROOT):
    source = project_root / SOURCE.relative_to(ROOT)
    classes = list(CLASSES)
    if order == 'reverse':
        classes.reverse()
    if order == 'shuffle':
        random.Random(229).shuffle(classes)
    if source.exists():
        raise ValueError('Refusing to overwrite an existing acceptance suite')
    source.parent.mkdir(parents=True, exist_ok=True)
    try:
        source.write_text('''package com.dsbuilder.ds.app

import org.junit.runner.RunWith
import org.junit.runners.Suite
import org.junit.experimental.categories.Category
import com.dsbuilder.testing.IntegrationTest

@RunWith(Suite::class)
@Category(IntegrationTest::class)
@Suite.SuiteClasses(''' + ', '.join(c+'::class' for c in classes) + ''')
class MigrationOrderAcceptanceTest
''')
        with tempfile.TemporaryDirectory(prefix='dsbuilder-db-order-') as tmp:
            init = Path(tmp)/'order.init.gradle'
            init.write_text('''allprojects {
    tasks.withType(Test).matching { it.name == 'integrationTest' }.configureEach {
        setIncludes(['**/MigrationOrderAcceptanceTest.class'])
        outputs.upToDateWhen { false }
        outputs.cacheIf { false }
        beforeTest { descriptor ->
            new File(System.getProperty('verification.order.output')).append("${descriptor.className}#${descriptor.name}\\n")
        }
    }
}
''')
            output.parent.mkdir(parents=True, exist_ok=True)
            observed = output.with_suffix('.order.txt'); observed.unlink(missing_ok=True)
            command = ['./gradlew', ':runtime:integrationTest', '-PintegrationForks=1', '-I', str(init),
                       '-Dverification.order.output='+str(observed.resolve())]
            with output.with_suffix('.log').open('w') as log:
                result = subprocess.run(command, cwd=project_root/'backend-kt/ds-service', stdout=log, stderr=subprocess.STDOUT)
            events = observed.read_text().splitlines() if observed.exists() else []
            actual = list(dict.fromkeys(e.split('#')[0].rpartition('.')[2] for e in events))
            output.write_text(json.dumps({'order': order, 'seed': 229, 'expected': classes,
                                         'actual': actual, 'tests': events, 'exit': result.returncode}, indent=2)+'\n')
            if result.returncode or actual != classes:
                raise RuntimeError(f'DB suite failed or order was not observed; see {output}')
    finally:
        source.unlink(missing_ok=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('order', choices=['original', 'reverse', 'shuffle'])
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--root', type=Path, default=ROOT)
    args = parser.parse_args()
    run(args.order, args.output, args.root.resolve())
