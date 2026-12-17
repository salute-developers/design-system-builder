"""Проверки реальных ресурсов, отрицательных случаев и сохранения данных при сбое."""
import copy
import json
from pathlib import Path
import shutil
import tempfile
import unittest
from unittest.mock import Mock, patch

from compose_seed import (SeedError, apply_adaptation, archive_files, canonical, check_warning_result,
                          coverage, digest, preview_matrix, safe_path)
from refresh_compose_seed import replace_resources, refresh
from validate_compose_seed import ROOT, check, check_upstream, load, MANIFEST


class SeedTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.manifest = load(ROOT, MANIFEST)
        cls.adaptation = load(ROOT, cls.manifest['adaptation']['path'])
        cls.raw = (ROOT / cls.manifest['sources']['components']['archive']).read_bytes()

    def test_current_bundle_and_multiaxis_matrix(self):
        result = check(ROOT)
        self.assertEqual(144, result['coverage']['configurationCount'])
        self.assertEqual(74, len(result['coverage']['covered']))
        entry = next(x for x in result['matrix'] if x['style'] == 'text-field')
        self.assertTrue(any(c.get('size') == 'm' and c.get('label-placement') == 'outer'
                            and c.get('required-placement') == 'start' for c in entry['combinations']))

    def test_missing_compose_component_has_named_error_even_without_properties(self):
        from seed_checks import verify_compose
        entry = dict(componentName='Button', styleName='button', config={})
        with self.assertRaisesRegex(SeedError, 'Button: компонент отсутствует в Compose Core'):
            verify_compose(ROOT, [entry], [])

    def test_fast_check_rejects_broken_state_token_and_nested_style(self):
        from seed_checks import verify_compose
        metadata = [dict(componentName='Button', params=[dict(id='text')])]
        for prop in (dict(type='color', states=[dict(value='unknown.color')]),
                     dict(type='component_style', value='unknown.style'),
                     dict(type='component_style', value='button.unknown')):
            config = dict(invariants=dict(text=prop))
            entries = [dict(componentName='button', styleName='button', config=config)]
            with self.assertRaisesRegex(SeedError, 'unknown'):
                verify_compose(ROOT, entries, metadata)

    def test_canonical_matches_importer_examples(self):
        for name in ('CheckBox', 'check-box', 'CHECK_BOX'):
            self.assertEqual('checkbox', canonical(name))
        self.assertEqual('кнопка1', canonical('Кнопка-1'))

    def test_unknown_component_missing_coverage_and_stale_exceptions(self):
        meta = [{'componentName': 'A'}, {'componentName': 'B'}]
        package = {'components': [{'componentName': 'A', 'styleName': 'default'}]}
        with self.assertRaisesRegex(SeedError, 'Нет конфигураций'):
            coverage(meta, package, [])
        with self.assertRaisesRegex(SeedError, 'Устаревшее'):
            coverage(meta, package, [{'component': 'A', 'reason': 'reason'}])
        package['components'][0]['componentName'] = 'C'
        with self.assertRaisesRegex(SeedError, 'вне Core'):
            coverage(meta, package, [])

    def test_legacy_version_is_not_a_version_source(self):
        package = {'components': []}
        for version in (None, '', '0.6.0-rc', 'anything'):
            data = dict(package)
            if version is not None:
                data['version'] = version
            self.assertEqual(0, coverage([], data, [])['configurationCount'])

    def test_adaptations_reproduce_bundled_files_byte_exact(self):
        output = apply_adaptation(archive_files(self.raw, 'components'), self.adaptation)
        for name, value in output.items():
            self.assertEqual((ROOT / 'local-dev/design-system/components' / name).read_bytes(), value, name)

    def test_changed_source_expected_value_and_double_apply_fail(self):
        files = archive_files(self.raw, 'components')
        output = apply_adaptation(files, self.adaptation)
        with self.assertRaisesRegex(SeedError, 'дерево'):
            apply_adaptation(output, self.adaptation)
        broken = copy.deepcopy(self.adaptation)
        broken['operations'][0]['expected'] = 'changed'
        with self.assertRaisesRegex(SeedError, 'исходное значение'):
            apply_adaptation(files, broken)

    def test_rename_conflict_preserves_input(self):
        files = archive_files(self.raw, 'components')
        before = dict(files)
        broken = copy.deepcopy(self.adaptation)
        operation = next(o for o in broken['operations'] if o['op'] == 'rename')
        operation['to'] = operation['path'].rsplit('/', 1)[-1]
        with self.assertRaisesRegex(SeedError, 'конфликт'):
            apply_adaptation(files, broken)
        self.assertEqual(before, files)

    def test_path_escape_and_symlink_are_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for path in ('../escape', '/absolute', 'folder/../../escape', 'a\\b'):
                with self.assertRaises(SeedError):
                    safe_path(root, path)
            (root / 'link').symlink_to('/tmp')
            with self.assertRaises(SeedError):
                safe_path(root, 'link/outside')

    def test_changed_hash_missing_extra_file_and_ambiguous_names(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            shutil.copytree(ROOT / 'local-dev/design-system', root / 'local-dev/design-system')
            shutil.copytree(ROOT / 'local-dev/compose-preview', root / 'local-dev/compose-preview')
            name = next(iter(self.manifest['files']))
            path = root / name
            original = path.read_bytes()
            path.write_bytes(original + b' ')
            with self.assertRaisesRegex(SeedError, 'SHA-256'):
                check(root)
            path.unlink()
            with self.assertRaisesRegex(SeedError, 'Состав'):
                check(root)
        with self.assertRaisesRegex(SeedError, 'Неоднозначное'):
            coverage([{'componentName': 'CheckBox'}, {'componentName': 'check-box'}], {'components': []}, [])

    def test_backend_resource_hash_and_source_drift_are_rejected(self):
        from update_backend_compose_seed import BACKEND_SEED
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for sub in ('design-system', 'compose-preview'):
                shutil.copytree(ROOT / 'local-dev' / sub, root / 'local-dev' / sub)
            target = root / BACKEND_SEED
            target.parent.mkdir(parents=True)
            shutil.copy2(ROOT / BACKEND_SEED, target)
            target.write_bytes(target.read_bytes() + b' ')
            with self.assertRaisesRegex(SeedError, 'SHA-256'):
                check(root)
            resource = json.loads(target.read_bytes())
            resource['sources']['switch_config.json'] = '0' * 64
            target.write_text(json.dumps(resource))
            manifest = load(root, MANIFEST)
            manifest['backendSeed']['sha256'] = digest(target.read_bytes())
            (root / MANIFEST).write_text(json.dumps(manifest))
            with self.assertRaisesRegex(SeedError, 'Backend-сид устарел'):
                check(root)

    def test_atomic_replacement_rolls_back_on_io_failure(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory) / 'root'; staged = Path(directory) / 'staged'
            root.mkdir(); staged.mkdir()
            for name in ('a', 'b'):
                (root / name).write_text('old'); (staged / name).write_text('new')
            def fail_second(source, destination):
                if source.name == 'b':
                    raise OSError('disk error')
                shutil.copy2(source, destination)
            with self.assertRaises(OSError):
                replace_resources(root, staged, ['a', 'b'], fail_second)
            self.assertEqual(['old', 'old'], [(root / n).read_text() for n in ('a', 'b')])

    def test_refresh_failures_leave_working_bundle_unchanged(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for sub in ('design-system', 'compose-preview'):
                shutil.copytree(ROOT / 'local-dev' / sub, root / 'local-dev' / sub)
            shutil.copy2(ROOT / 'local-dev/README.md', root / 'local-dev/README.md')
            snapshot = {str(p.relative_to(root)): p.read_bytes() for p in root.rglob('*') if p.is_file()}
            props = 'theme-name=sdds_serv\ntheme-version=0.9.0\ncomponents-name=sdds_serv\ncomponents-version=0.18.0'
            def unavailable(url):
                raise SeedError('source offline')
            def archives(url):
                kind = 'components' if '/components/' in url else 'theme'
                return (ROOT / self.manifest['sources'][kind]['archive']).read_bytes()
            for read in (unavailable, archives):
                with patch('refresh_compose_seed.subprocess.check_output', side_effect=['a' * 40, props]):
                    if read is unavailable:
                        with self.assertRaisesRegex(SeedError, 'offline'):
                            refresh(root, root, ROOT / self.manifest['preview']['path'], 'b' * 40, read)
                    else:
                        # Обновление предполагаемого source tree требует явного согласования правок.
                        changed = json.loads((root / self.manifest['adaptation']['path']).read_bytes())
                        changed['sourceTreeSha256'] = '0' * 64
                        (root / self.manifest['adaptation']['path']).write_text(json.dumps(changed))
                        snapshot[str(Path(self.manifest['adaptation']['path']))] = (root / self.manifest['adaptation']['path']).read_bytes()
                        with self.assertRaisesRegex(SeedError, 'дерево'):
                            refresh(root, root, ROOT / self.manifest['preview']['path'], 'b' * 40, read)
                self.assertEqual(snapshot, {str(p.relative_to(root)): p.read_bytes() for p in root.rglob('*') if p.is_file()})

    def test_refresh_preserves_modified_missing_and_added_working_files(self):
        relative = 'local-dev/design-system/components/switch_config.json'
        for mutation in ('modified', 'missing', 'added'):
            with self.subTest(mutation=mutation), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                shutil.copytree(ROOT / 'local-dev/design-system', root / 'local-dev/design-system')
                path = root / relative
                if mutation == 'modified':
                    path.write_text(path.read_text() + ' ')
                elif mutation == 'missing':
                    path.unlink()
                else:
                    (path.parent / 'local_config.json').write_text('{}')
                before = {str(p.relative_to(root)): p.read_bytes() for p in root.rglob('*') if p.is_file()}
                with patch('refresh_compose_seed.subprocess.check_output') as command:
                    with self.assertRaisesRegex(SeedError, 'switch_config|local_config'):
                        refresh(root, root, root, 'b' * 40)
                    command.assert_not_called()
                self.assertEqual(before, {str(p.relative_to(root)): p.read_bytes()
                                          for p in root.rglob('*') if p.is_file()})

    def test_readback_discards_previous_system_snapshot_before_any_failure(self):
        from check_compose_seed import Run
        with tempfile.TemporaryDirectory() as directory:
            run = Run.__new__(Run)
            run.directory = Path(directory)
            run.ds, run.tenant_id = '/new-system', 'theme'
            run.snapshot_ready, run.snapshot, run.exported = True, Path('previous-system'), {'old': True}
            run.api = Mock(side_effect=SeedError('new system unavailable'))
            with self.assertRaisesRegex(SeedError, 'unavailable'):
                run.readback()
            self.assertFalse(run.snapshot_ready)
            self.assertIsNone(run.snapshot)
            self.assertIsNone(run.exported)

    def test_readback_marks_only_successfully_fetched_current_snapshot_ready(self):
        from check_compose_seed import Run
        for fails in (True, False):
            with self.subTest(fetch_fails=fails), tempfile.TemporaryDirectory() as directory:
                run = Run.__new__(Run)
                run.directory = Path(directory)
                run.ds, run.tenant_id, run.env, run.base = '/current-system', 'theme', {}, 'http://isolated'
                run.project_id, run.system_id = 'project', 'current-system'
                run.snapshot_ready, run.snapshot = True, Path('previous-system')
                run.api = Mock(side_effect=[[], [], {'items': []}, {'components': []},
                    {'token': {'id': 'pat'}, 'secret': 'secret'}])
                run.command = Mock(side_effect=SeedError('fetch failed') if fails else None)
                with patch('seed_readback.verify_configurations', return_value={}):
                    if fails:
                        with self.assertRaisesRegex(SeedError, 'fetch failed'):
                            run.readback(source_theme=False)
                        self.assertFalse(run.snapshot_ready)
                    else:
                        run.readback(source_theme=False)
                        self.assertTrue(run.snapshot_ready)
                self.assertEqual(Path(directory) / 'snapshot', run.snapshot)

    def test_runner_forces_isolated_gateway_for_every_helper(self):
        from check_compose_seed import Run
        with tempfile.TemporaryDirectory() as directory:
            with patch.dict('os.environ', {'GATEWAY_URL': 'http://localhost:8080', 'DS_DATABASE_URL': 'shared'}):
                run = Run(Path(directory))
            self.assertNotEqual('http://localhost:8080', run.env['GATEWAY_URL'])
            self.assertEqual(run.base, run.env['DSBUILDER_GATEWAY_URL'])
            self.assertEqual(run.base, run.env['GATEWAY_URL'])
            self.assertNotIn('DS_DATABASE_URL', run.env)

    def test_theme_readback_catches_unused_token_and_checks_source_reference(self):
        from seed_readback import verify_theme
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory); (root / 'android').mkdir()
            (root / 'android/android_color.json').write_text(json.dumps({'light.color.a': '[general.green.400]'}))
            tokens = [dict(id='id', type='color', name='color.a')]
            values = [dict(tokenId='id', platform='android', mode='light', value=['#24B23E'], paletteRef='[general.green.400]')]
            with patch('seed_readback.FILES', {'color': 'android_color'}):
                self.assertEqual(1, verify_theme(root, tokens, values)['checked'])
                (root / 'android/android_color.json').write_text(json.dumps({'light.unused': '#FFFFFF'}))
                with self.assertRaisesRegex(SeedError, 'Отсутствует Android-токен'):
                    verify_theme(root, tokens, values)

    def test_readback_detects_lost_multiaxis_override_and_state(self):
        from seed_readback import resolved_props
        config = dict(props={'color': dict(type='color', default='token', states=[dict(state=['hovered'], value='hover')])},
                      variations=[dict(id='multi', binding=[dict(name='size', value='m'), dict(name='label', value='outer')],
                                       props={'offset': dict(type='dimension', value=6)})])
        expected = resolved_props(config, {'size': 'm', 'label': 'outer'})
        self.assertEqual(6, expected['offset']['value'])
        lost = copy.deepcopy(config); lost['variations'] = []
        self.assertNotEqual(expected, resolved_props(lost, {'size': 'm', 'label': 'outer'}))
        lost = copy.deepcopy(config); lost['props']['color'].pop('states')
        self.assertNotEqual(expected, resolved_props(lost, {'size': 'm', 'label': 'outer'}))

    def test_readback_detects_real_nested_view_reference_loss(self):
        from seed_readback import resolved_props
        config = json.loads((ROOT / 'local-dev/design-system/components/file_linear_progress_config.json').read_bytes())
        broken = copy.deepcopy(config)
        broken['variations'][0].pop('view')
        combination = dict(size='xs', view='negative')
        self.assertIn(combination, preview_matrix(config))
        expected = resolved_props(config, combination)
        self.assertEqual('progress-bar.negative', expected['progressBarStyle']['value'])
        self.assertNotEqual(expected, resolved_props(broken, combination))

    def test_repeated_state_set_matches_last_wins_import_contract(self):
        from seed_readback import normalize_property
        source = dict(type='color', default='base', states=[dict(state=['hovered'], value='old'),
                                                           dict(state=['HOVERED'], value='last')])
        exported = dict(type='color', default='base', states=[dict(state=['hovered'], value='last')])
        self.assertEqual(normalize_property(source), normalize_property(exported))

    def test_numeric_type_specialization_cannot_hide_value_loss(self):
        from seed_readback import verify_configurations
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name in ('expected', 'actual'):
                sub = root / name; sub.mkdir()
                (sub / 'meta.json').write_text(json.dumps(dict(components=[dict(componentName='a', styleName='a', config='a_config.json')])))
                (sub / 'a_config.json').write_text(json.dumps(dict(props={'value': dict(type='value' if name == 'expected' else 'integer', value=2)})))
            verify_configurations(root / 'expected', root / 'actual')
            (root / 'actual/a_config.json').write_text(json.dumps(dict(props={'value': dict(type='integer', value=3)})))
            with self.assertRaisesRegex(SeedError, 'Потеря значений'):
                verify_configurations(root / 'expected', root / 'actual')

    def test_placeholder_exception_is_exact_disabled_and_unused(self):
        from seed_readback import verify_theme
        group = dict(type='gradient', names=['placeholder'], modes=['dark'], serverType='color',
                     requireDisabled=True, requireUnused=True, reason='Проверка исключения',
                     expectedValue=[dict(kind='linear', locations=[0, 1], colors=['#FFFFFF', '#000000'], angle=90)])
        exceptions = dict(schemaVersion=1, groups=[group])
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory); (root / 'android').mkdir()
            path = root / 'android/android_gradient.json'
            path.write_text(json.dumps({'dark.placeholder': group['expectedValue']}))
            tokens = [dict(id='id', type='color', name='placeholder', enabled=False)]
            values = [dict(tokenId='id', platform='android', mode='dark', value=['#CCCCCCFF'])]
            with patch('seed_readback.FILES', {'gradient': 'android_gradient'}):
                result = verify_theme(root, tokens, values, exceptions, set())
                self.assertEqual(0, result['checked']); self.assertEqual(1, len(result['excluded']))
                tokens[0]['enabled'] = True
                with self.assertRaisesRegex(SeedError, 'отключённым color'):
                    verify_theme(root, tokens, values, exceptions, set())
                tokens[0]['enabled'] = False
                with self.assertRaisesRegex(SeedError, 'используется'):
                    verify_theme(root, tokens, values, exceptions, {'placeholder'})
                path.write_text(json.dumps({'dark.placeholder': [{'kind': 'linear', 'colors': ['#FF0000', '#000000']}]}))
                with self.assertRaisesRegex(SeedError, 'исходное значение'):
                    verify_theme(root, tokens, values, exceptions, set())

    def test_timed_out_process_keeps_redacted_diagnostics(self):
        import sys
        from check_compose_seed import Run
        with tempfile.TemporaryDirectory() as directory:
            run = Run(Path(directory)); run.token = 'test-secret-token'
            with self.assertRaisesRegex(SeedError, 'время ожидания'):
                run.command('timeout', [sys.executable, '-c',
                    'import time; print("test-secret-token", flush=True); time.sleep(10)'], timeout=0.1)
            log = (Path(directory) / 'timeout.log').read_text()
            self.assertIn('[redacted]', log); self.assertNotIn(run.token, log)

    def test_cleanup_removes_owned_stack_even_when_pat_revocation_fails(self):
        from check_compose_seed import Run
        with tempfile.TemporaryDirectory() as directory:
            run = Run(Path(directory)); run.started = True; run.pat_id = 'issued-by-this-run'
            calls = []
            with patch.object(run, 'login'), patch.object(run, 'api', side_effect=SeedError('revoke failed')), \
                    patch.object(run, 'command', side_effect=lambda name, args, **kw: calls.append((name, args))):
                with self.assertRaisesRegex(SeedError, 'revoke failed'):
                    run.cleanup()
            self.assertTrue(any(name == 'docker-cleanup' and '--volumes' in args for name, args in calls))
            self.assertIn(('docker-image-cleanup', ['docker', 'image', 'rm', run.project + ':test']), calls)

    def test_readback_cannot_hide_changed_default_or_removed_choice(self):
        from seed_readback import verify_bindings
        source = dict(bindings=[dict(name='size', type='enum', values=['s', 'm'], defaultValue='m')])
        verify_bindings(source, source, 'component')
        for mutate in ('default', 'choice', 'axis'):
            actual = copy.deepcopy(source)
            if mutate == 'default': actual['bindings'][0]['defaultValue'] = 's'
            if mutate == 'choice': actual['bindings'][0]['values'] = ['m']
            if mutate == 'axis': actual['bindings'] = []
            with self.assertRaises(SeedError):
                verify_bindings(source, actual, 'component')

    def test_compose_ignores_neighboring_dotenv_database_override(self):
        import os
        import subprocess
        from check_compose_seed import Run
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            run = Run(root / 'reports')
            compose = root / 'compose.yml'
            shutil.copy2(ROOT / 'backend-kt/docker-compose.local.yml', compose)
            (root / '.env').write_text('DS_DATABASE_URL=jdbc:postgresql://shared-db:5432/userdata\n')
            command = list(run.compose)
            command[command.index('--file') + 1] = str(compose)
            self.assertEqual(os.devnull, command[command.index('--env-file') + 1])
            result = subprocess.run(command + ['config', '--format', 'json'], env=run.env, capture_output=True, text=True, check=True)
            config = json.loads(result.stdout)
            self.assertEqual('jdbc:postgresql://ds-db:5432/ds_registry', config['services']['backend']['environment']['DS_DATABASE_URL'])

    def test_api_cannot_substitute_preview_build_or_core(self):
        from seed_readback import verify_preview_binding
        manifest = self.manifest
        response = dict(metaSha256=manifest['core']['apiMetaSha256'], coreRelease=manifest['core'], buildId=manifest['preview']['build'])
        published = dict(version=manifest['preview']['build'], apiMetaSha256=manifest['core']['apiMetaSha256'])
        verify_preview_binding(response, published, manifest)
        for field in ('buildId', 'metaSha256'):
            changed = dict(response); changed[field] = 'different'
            with self.assertRaises(SeedError): verify_preview_binding(changed, published, manifest)
        published['version'] = 'different'
        with self.assertRaisesRegex(SeedError, 'другую сборку'):
            verify_preview_binding(response, published, manifest)

    def test_import_recorder_forwards_chunked_json_and_keeps_structured_response(self):
        import http.client
        from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
        from threading import Thread
        from urllib.parse import urlparse
        from seed_http import capture_import
        class Echo(BaseHTTPRequestHandler):
            def log_message(self, *args): pass
            def do_POST(self):
                body = self.rfile.read(int(self.headers['Content-Length']))
                self.send_response(200); self.send_header('Content-Length', str(len(body))); self.end_headers(); self.wfile.write(body)
        backend = ThreadingHTTPServer(('127.0.0.1', 0), Echo)
        thread = Thread(target=backend.serve_forever, daemon=True); thread.start()
        try:
            with capture_import(f'http://127.0.0.1:{backend.server_port}') as (url, reports):
                parsed = urlparse(url); client = http.client.HTTPConnection(parsed.hostname, parsed.port, timeout=5)
                client.request('POST', '/component-config/import', body=iter([b'{"unknown', b'Properties":["test"]}']),
                               headers={'Content-Type': 'application/json'}, encode_chunked=True)
                response = client.getresponse(); self.assertEqual(200, response.status)
                self.assertEqual({'unknownProperties': ['test']}, json.loads(response.read())); client.close()
            self.assertEqual([dict(status=200, body={'unknownProperties': ['test']})], reports)
        finally:
            backend.shutdown(); backend.server_close(); thread.join()

    def test_upstream_compares_declared_versions_across_dev_commits(self):
        def read(url):
            if url.endswith('sdds.serv.compose/gradle.properties'):
                return b'theme-version=0.9.0\ncomponents-version=0.19.0\n'
            return b'versionMajor=0\nversionMinor=58\nversionPatch=0\n'
        commit = self.manifest['sources']['android']['commit']
        self.assertFalse(check_upstream(self.manifest, read, lambda: commit)['changed'])
        self.assertFalse(check_upstream(self.manifest, read, lambda: 'a' * 40)['changed'])

    def test_upstream_detects_change_and_source_outage(self):
        def read(url):
            if url.endswith('sdds.serv.compose/gradle.properties'):
                return b'theme-version=0.9.0\ncomponents-version=0.19.0\n'
            return b'versionMajor=0\nversionMinor=57\nversionPatch=0\n'
        result = check_upstream(self.manifest, read, lambda: 'a' * 40)
        self.assertTrue(result['changed'])
        self.assertEqual('a' * 40, result['commit'])
        def unavailable(url):
            raise OSError('offline')
        with self.assertRaises(OSError):
            check_upstream(self.manifest, unavailable, lambda: 'a' * 40)

    def test_inherited_boolean_bindings_and_missing_defaults(self):
        config = dict(bindings=[dict(name='on', type='boolean', defaultValue=False),
                                dict(name='size', values=['s', 'm'], defaultValue='m')],
                      variations=[dict(id='parent', binding=[dict(name='size', value='s')]),
                                  dict(id='child', parent='parent', binding=[dict(name='on', value=True)])])
        matrix = preview_matrix(config)
        self.assertIn({'on': True, 'size': 's'}, matrix)
        config['bindings'][0].pop('defaultValue')
        with self.assertRaisesRegex(SeedError, 'по умолчанию'):
            preview_matrix(config)

    def test_success_with_loss_or_unknown_warning_is_failure(self):
        for code in ('unknown_icon', 'unknown_state', 'unsupported_property', 'unsupported_asset', 'new_code'):
            with self.assertRaisesRegex(SeedError, code):
                check_warning_result(dict(type='success', warnings=[dict(code=code, path='$.property')]))
        check_warning_result(dict(type='success', warnings=[]))


if __name__ == '__main__':
    unittest.main()
