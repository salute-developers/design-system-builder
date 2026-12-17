import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

from check_web_seed import WebRun, execute, verify_export, verify_library, verify_links
from compose_seed import SeedError
from validate_web_seed import check, verify


class WebSeedTest(unittest.TestCase):
    def setUp(self):
        self.item = dict(name='Button', appearances=[dict(name='default')])
        self.seed = dict(components=[self.item], dependencies=[])
        self.manifest = dict(components=['Button'])
        self.meta = [dict(componentName='Button', params=[dict(id='text', type='color')])]

    def validate(self):
        verify(self.seed, dict(properties={'Button': {'text': 'color'}}), self.meta, self.manifest, {'a'})

    def test_hash(self):
        with patch('validate_web_seed.digest', return_value='bad'):
            with self.assertRaisesRegex(SeedError, 'SHA-256'):
                check()

    def test_invalid_references(self):
        self.validate()
        for field in ('token', 'prop', 'property'):
            with self.subTest(field=field):
                self.item[field] = 'missing'
                with self.assertRaisesRegex(SeedError, 'Button.*missing'):
                    self.validate()
                del self.item[field]

    def test_broken_axes_and_styles(self):
        self.item['variations'] = [dict(name='view', styles=[dict(name='primary')])]
        for field, value in [('defaults', {'view': 'absent'}), ('values', {'view': {'absent': []}}),
                             ('variations', ['absent']), ('combinations', [dict(styles={'view': 'absent'})])]:
            with self.subTest(field=field), self.assertRaisesRegex(SeedError, 'absent'):
                self.item['appearances'] = [dict(name='default', **{field: value})]
                self.validate()
        self.item['propertyVariations'] = [dict(property='text', variation='unknown')]
        with self.assertRaisesRegex(SeedError, 'unknown'):
            self.validate()

    def test_core_component_with_no_required_properties(self):
        with self.assertRaisesRegex(SeedError, 'Button'):
            verify(self.seed, dict(properties={'Button': {}}), [], self.manifest, set())

    def test_adjustment_must_match_property_platform_and_parameter(self):
        self.meta[0]['params'][0]['paramName'] = 'textColor'
        adjustment = dict(platform='web', param='textColor')
        self.item['appearances'][0]['invariants'] = [dict(prop='text', adjust=[adjustment])]
        self.validate()
        for key in ('platform', 'param'):
            with self.subTest(key=key), patch.dict(adjustment, {key: 'missing'}):
                with self.assertRaisesRegex(SeedError, 'missing'):
                    self.validate()

    def test_markdown_summary(self):
        with tempfile.TemporaryDirectory() as directory:
            run = WebRun(Path(directory))
            data = run.stage('files', run.files)
            text = (run.directory / 'report.md').read_text()
            self.assertIn(data['core']['version'], text)
            self.assertIn(data['plugin'], text)
            self.assertIn(f"Компонентов: {len(data['components'])}", text)
            self.assertIn('Длительность', text)

    def test_unknown_property_state(self):
        self.item['appearances'][0]['invariants'] = [dict(prop='text', state='hovered', token='a')]
        with self.assertRaisesRegex(SeedError, 'hovered'):
            self.validate()
        self.meta[0]['params'].append(dict(id='text', type='color', state='hovered'))
        self.validate()

    def test_console_diagnostics_after_success(self):
        with tempfile.TemporaryDirectory() as directory:
            run = WebRun(Path(directory))
            run.names = ['Button']
            run.browser = Mock()
            response = [dict(component='Button', response=dict(type='success'))]
            (run.directory / 'browser-results.json').write_text(json.dumps(response))
            console = run.directory / 'browser-console.json'
            warning = dict(type='warning', message='deprecated')
            console.write_text(json.dumps([warning]))
            self.assertEqual([warning], run.preview_check()['consoleWarnings'])
            for kind in ('error', 'crash'):
                console.write_text(json.dumps([warning, dict(type=kind, message='render')]))
                with self.subTest(kind=kind), self.assertRaisesRegex(SeedError, 'render'):
                    run.preview_check()

    def test_missing_component(self):
        self.manifest['components'] = []
        with self.assertRaisesRegex(SeedError, 'Button'):
            self.validate()

    def test_incompatible_property(self):
        self.meta[0]['params'][0]['type'] = 'value'
        with self.assertRaisesRegex(SeedError, 'Button.*text'):
            self.validate()

    def test_missing_dependency(self):
        self.seed['dependencies'].append(dict(parent='Button', child='Missing', type='reuse'))
        with self.assertRaisesRegex(SeedError, 'Missing'):
            self.validate()

    def test_export(self):
        verify_export(self.seed, [dict(componentName='button', styleName='default')])
        with self.assertRaisesRegex(SeedError, 'button'):
            verify_export(self.seed, [])

    def test_nested_and_renamed_library_exports(self):
        with tempfile.TemporaryDirectory() as directory:
            out = Path(directory)
            module = out / 'components/Tabs'
            module.mkdir(parents=True)
            (out / 'index.d.ts').write_text("export * from './components/Tabs';")
            declarations = module / 'index.d.ts'
            declarations.write_text("export { Tabs, Item } from './Tabs';")
            data = dict(components=[dict(name='Tabs'), dict(name='TabItem')],
                        dependencies=[dict(parent='Tabs', child='TabItem', type='compose')])
            manifests = {'TabItem': {'exports': ['Item']}}
            verify_library(data, out, manifests)
            declarations.write_text("export { Tabs } from './Tabs';")
            with self.assertRaisesRegex(SeedError, 'TabItem'):
                verify_library(data, out, manifests)

    def test_lost_token_on_readback(self):
        with tempfile.TemporaryDirectory() as directory:
            self.item['appearances'][0]['invariants'] = [
                dict(prop='text', token='text.primary'), dict(prop='icon', token='text.primary')]
            props = {'text': {'default': 'text.primary'}, 'icon': {'default': 'bad'}}
            (Path(directory) / 'config.json').write_text(json.dumps(dict(props=props)))
            entries = [dict(componentName='button', styleName='default', config='config.json')]
            with self.assertRaisesRegex(SeedError, 'text.primary'):
                verify_links(self.seed, Path(directory), entries)

    def test_incomplete_render(self):
        with tempfile.TemporaryDirectory() as directory:
            run = WebRun(Path(directory))
            run.files()
            run.browser = Mock()
            (run.directory / 'browser-results.json').write_text('[]')
            with self.assertRaisesRegex(SeedError, 'Button'):
                run.preview_check()

    def test_failed_stage_never_passes_and_cleanup_runs(self):
        for stage, error in [('start', FileNotFoundError('docker')), ('generate', SeedError('build')),
                             ('preview_check', TimeoutError('browser'))]:
            with self.subTest(stage=stage), tempfile.TemporaryDirectory() as directory:
                run = WebRun(Path(directory))
                for method in ('start', 'publish', 'readback', 'generate', 'preview_check', 'cleanup'):
                    setattr(run, method, Mock(return_value=None))
                getattr(run, stage).side_effect = error
                self.assertEqual(1, execute(run))
                run.cleanup.assert_called_once()
                self.assertEqual('failed', json.loads((run.directory / 'report.json').read_text())['status'])
                if stage == 'generate':
                    run.preview_check.assert_called_once()
