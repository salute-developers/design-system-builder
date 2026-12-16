#!/usr/bin/env python3
"""Изолированный сквозной прогон закреплённого Compose-сида."""
import argparse
import json
import os
from pathlib import Path
import shutil
import signal
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
import zipfile

from compose_seed import SeedError, require, config_strings
from validate_compose_seed import MANIFEST, ROOT, check, load, write_report


def free_port():
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        return sock.getsockname()[1]


class Run:
    platform = "compose"

    def __init__(self, directory):
        self.directory = directory.resolve()
        self.directory.mkdir(parents=True, exist_ok=True)
        require(not any(self.directory.iterdir()), 'Каталог отчёта уже занят; выберите новый --report-dir')
        self.report = dict(status='failed', stages=[], platform=self.platform,
                           sha=subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip())
        self.env = dict(os.environ)
        # Не наследуем пользовательские секреты и переназначения баз/хранилищ.
        for name in list(self.env):
            if name.startswith(('DS_', 'DSBUILDER_', 'COMPOSE_', 'BACKEND_', 'KEYCLOAK_',
                                'DOCUMENTATION_', 'MINIO_', 'PROJECTS_', 'AI_', 'JAVA_TOOL_OPTIONS')):
                self.env.pop(name)
        self.project = 'ds-seed-' + uuid.uuid4().hex[:12]
        keys = ('BACKEND_HTTP_PORT', 'KEYCLOAK_LOCAL_PORT', 'DS_DB_PORT', 'DOCUMENTATION_DB_PORT',
                'MINIO_PUBLIC_PORT', 'MINIO_CONSOLE_PORT')
        ports = set()
        for name in keys:
            port = free_port()
            while port in ports:
                port = free_port()
            ports.add(port)
            self.env[name] = str(port)
        self.base = 'http://localhost:' + self.env['BACKEND_HTTP_PORT']
        self.env['DSBUILDER_CLI'] = str(ROOT / 'frontend-kt/cli/build/install/cli-jvm/bin/dsbuilder')
        self.env.update(BACKEND_IMAGE=self.project + ':test', KEYCLOAK_ISSUER=self.base + '/realms/dsbuilder',
                        BACKEND_PUBLIC_URL=self.base, DSBUILDER_GATEWAY_URL=self.base, GATEWAY_URL=self.base,
                        COMPOSE_PREVIEW_PLUGIN_ZIP=str(ROOT / 'local-dev/compose-preview/preview-compose-plugin.zip'),
                        WEB_PREVIEW_PLUGIN_ZIP=str(ROOT / 'local-dev/web-preview/preview-web-plugin.zip'))
        self.compose = ['docker', 'compose', '--env-file', os.devnull, '--project-name', self.project,
                        '--file', str(ROOT / 'backend-kt/docker-compose.local.yml')]
        self.token = None
        self.started = False
        self.pat_id = None
        self.pat = None
        self.refresh_token = None

    def command(self, name, args, cwd=ROOT, env=None, timeout=1800):
        log = self.directory / (name + '.log')
        # Команды не содержат секретов; вывод CLI может их содержать, поэтому фильтруем перед сохранением.
        timed_out = False
        with subprocess.Popen([str(x) for x in args], cwd=cwd, env=env or self.env,
                              stdout=subprocess.PIPE, stderr=subprocess.STDOUT, start_new_session=True) as process:
            try:
                raw, _ = process.communicate(timeout=timeout)
            except subprocess.TimeoutExpired:
                timed_out = True
                os.killpg(process.pid, signal.SIGKILL)
                raw, _ = process.communicate()
        output = raw.decode(errors='replace')
        for secret in (self.token, self.pat, self.refresh_token):
            if secret:
                output = output.replace(secret, '[redacted]')
        log.write_text(output)
        require(not timed_out, f'{name}: превышено время ожидания, см. {log.name}')
        require(process.returncode == 0, f'{name}: код {process.returncode}, см. {log.name}')
        return output

    def api(self, method, path, body=None):
        headers = {'Content-Type': 'application/json'}
        if self.token:
            headers['Authorization'] = 'Bearer ' + self.token
        request = urllib.request.Request(self.base + path, method=method, headers=headers,
                                         data=json.dumps(body).encode() if body is not None else None)
        try:
            with urllib.request.urlopen(request, timeout=180) as response:
                raw = response.read()
                return json.loads(raw) if raw else None
        except urllib.error.HTTPError as error:
            # Не сохраняем заголовки авторизации.
            raise SeedError(f'{method} {path}: HTTP {error.code}, {error.read().decode()[:2000]}') from error

    def login(self):
        data = urllib.parse.urlencode(dict(grant_type='password', client_id='dsbuilder-api',
                                           username='admin@example.com', password='password')).encode()
        with urllib.request.urlopen(self.base + '/realms/dsbuilder/protocol/openid-connect/token', data, timeout=60) as res:
            session = json.load(res)
        self.token = session['access_token']
        self.refresh_token = session.get('refresh_token')
        return session

    def stage(self, name, operation):
        stage = dict(name=name, status='failed')
        self.report['stages'].append(stage)
        started = time.monotonic()
        print(f'[{self.platform}-seed] {name}', flush=True)
        try:
            result = operation()
            if result is not None:
                stage['data'] = result
            stage['status'] = 'passed'
        except Exception as error:
            stage['error'] = str(error)
            raise
        finally:
            stage['seconds'] = round(time.monotonic() - started, 2)
            write_report(self.report, self.directory)
        return result

    def start(self):
        config = json.loads(self.command('docker-config', self.compose + ['config', '--format', 'json']))
        environment = config['services']['backend']['environment']
        require(environment['DS_DATABASE_URL'] == 'jdbc:postgresql://ds-db:5432/ds_registry'
                and environment['PROJECTS_DATABASE_URL'] == 'jdbc:postgresql://projects-db:5432/projects_service'
                and environment['DS_PLUGIN_S3_ENDPOINT'] == 'http://minio:9000'
                and environment['DS_COMPOSE_SEED_CORE_CHANNEL'] == 'dev',
                'Compose направляет тестовый backend за пределы изолированного проекта')
        self.command('backend-build', ['./gradlew', '-p', 'app', 'shadowJar'], ROOT / 'backend-kt')
        self.command('cli-build', ['./gradlew', ':cli:installJvmDist'], ROOT / 'frontend-kt')
        self.started = True
        self.command('docker-up', self.compose + ['up', '--build', '--detach', '--wait', '--wait-timeout', '240'], timeout=600)
        self.bootstrap_lookup()
        self.login()
        return dict(project=self.project, gateway=self.base)

    def bootstrap_lookup(self):
        # Та же конфигурация клиента, что bootstrap_projects_lookup_client в start-local.sh.
        base = 'http://localhost:' + self.env['KEYCLOAK_LOCAL_PORT']
        data = urllib.parse.urlencode(dict(client_id='admin-cli', grant_type='password',
                                           username='admin', password='admin')).encode()
        with urllib.request.urlopen(base + '/realms/master/protocol/openid-connect/token', data, timeout=60) as res:
            admin = json.load(res)['access_token']
        def call(method, path, body=None):
            req = urllib.request.Request(base + '/admin/realms/dsbuilder/' + path, method=method,
                headers={'Authorization': 'Bearer ' + admin, 'Content-Type': 'application/json'},
                data=json.dumps(body).encode() if body is not None else None)
            with urllib.request.urlopen(req, timeout=60) as res:
                raw = res.read()
                return json.loads(raw) if raw else None
        call('POST', 'clients', dict(clientId='projects-service', enabled=True, protocol='openid-connect',
             publicClient=False, clientAuthenticatorType='client-secret', secret='projects-service-secret',
             standardFlowEnabled=False, directAccessGrantsEnabled=False, serviceAccountsEnabled=True))
        client = call('GET', 'clients?clientId=projects-service')[0]['id']
        account = call('GET', f'clients/{client}/service-account-user')['id']
        management = call('GET', 'clients?clientId=realm-management')[0]['id']
        roles = [r for r in call('GET', f'clients/{management}/roles') if r['name'] in ('query-users', 'view-users', 'view-clients')]
        require(len(roles) == 3, 'Не найдены роли lookup клиента')
        call('POST', f'users/{account}/role-mappings/clients/{management}', roles)

    def seed(self):
        self.command('bootstrap', ['./backend-kt/bootstrap-base.sh'])
        self.command('publish-plugin', ['./publish-preview-plugin.sh', '--platform', 'compose', '--channel', 'dev',
                                        '--from', self.env['COMPOSE_PREVIEW_PLUGIN_ZIP'], '--register-core'])
        self.command('publish-icons', ['./publish-local-icons.sh', '--from', 'local-dev/icons/icons-manifest.json', '--gateway-url', self.base])
        self.stage('automatic-baseline', self.automatic)
        from seed_http import capture_import
        with capture_import(self.base) as (proxy, reports):
            self.command('seed', ['./seed-local-design-system.sh', '--name', self.project, '--package',
                                   'local-dev/design-system/components', '--theme-package', 'local-dev/design-system/theme',
                                   '--gateway-url', proxy, '--skip-publish'])
        (self.directory / 'import-reports.json').write_text(json.dumps(reports, ensure_ascii=False, indent=2))
        require(reports, 'Не получен структурированный ответ импорта')
        for response in reports:
            require(response['status'] == 200, 'Импорт вернул ошибку')
            body = response['body']
            for field in ('rejected', 'unresolvedTokens', 'unresolvedComponentStyles', 'unknownProperties',
                          'unknownStates', 'typeMismatches'):
                require(field in body and not body[field], f'Импорт: {field}: {body.get(field)}')
        self.login()
        projects = self.api('GET', '/api/projects')
        require(len(projects) == 1, 'Неверный состав тестовых проектов')
        self.project_id = projects[0]['id']
        prefix = f'/api/projects/{self.project_id}/design-systems'
        systems = self.api('GET', prefix)
        system = next(x for x in systems if x['name'] == self.project)
        self.system_id = system['id']
        self.ds = prefix + '/' + self.system_id
        self.tenant_id = self.api('GET', self.ds + '/tenants')[0]['id']
        # Новая ДС также содержит Web-baseline. Закрепляем его за тем же точным Core,
        # который bootstrap импортировал из комплектного Web ZIP; не выбираем latest.
        with zipfile.ZipFile(self.env['WEB_PREVIEW_PLUGIN_ZIP']) as archive:
            web_manifest = json.loads(archive.read('preview-plugin.json'))
        from select_core_release import find_release
        def load_web(channel, offset, limit):
            query = urllib.parse.urlencode(dict(platform='web', channel=channel, offset=offset, limit=limit))
            return self.api('GET', self.ds + '/core-releases?' + query)
        release = find_release(load_web, manifest=web_manifest)
        context = self.api('GET', self.ds + '/core-settings')['context']
        self.api('PUT', self.ds + '/core-settings/web', dict(channel=release['channel'], releaseId=release['releaseId'],
            expectedDraftId=context['draftId'], expectedCoreSelectionRevision=context['coreSelectionRevision']))
        self.preview = self.api('GET', self.ds + '/preview/compose?version=draft')
        manifest = load(ROOT, MANIFEST)
        with urllib.request.urlopen(self.preview['pluginUrl'].rstrip('/') + '/preview-plugin.json', timeout=60) as response:
            published = json.load(response)
        from seed_readback import verify_preview_binding
        verify_preview_binding(self.preview, published, manifest)
        return dict(projectId=self.project_id, designSystemId=self.system_id, tenantId=self.tenant_id,
                    preview=self.preview)

    def automatic(self):
        """Новая ДС и штатная тема: никакого ручного импорта до проверки матрицы превью."""
        self.login()
        projects = self.api('GET', '/api/projects')
        require(len(projects) == 1, 'Неверный состав тестовых проектов')
        self.project_id = projects[0]['id']
        prefix = f'/api/projects/{self.project_id}/design-systems'
        system = self.api('POST', prefix, dict(name=self.project + '-automatic', projectName=self.project + '-automatic'))
        self.system_id = system['id']
        self.ds = prefix + '/' + self.system_id
        theme = self.api('POST', self.ds + '/tenants', dict(name='Automatic theme'))
        self.tenant_id = theme['id']
        context = self.api('GET', self.ds + '/core-settings')['context']
        core = load(ROOT, MANIFEST)['core']
        selected = [r for r in context['coreReleases'] if r['platform'] == 'compose']
        require(len(selected) == 1, 'Новая ДС не закрепила Compose Core')
        release = selected[0]
        require({k: release[k] for k in ('libraryId', 'platform', 'version')} == {k: core[k] for k in ('libraryId', 'platform', 'version')} and
                release['metaSha256'] == core['apiMetaSha256'] and release.get('selectionMode', 'pinned') == 'pinned',
                'Новая ДС выбрала другой Compose Core')
        changes = self.api('GET', self.ds + '/changes')
        require(all(item['entityType'] == 'tenant' for item in changes), 'Сид попал в пользовательские правки')
        self.preview = self.api('GET', self.ds + '/preview/compose?version=draft')
        directory = self.directory
        automatic = directory / 'automatic'
        automatic.mkdir()
        shutil.copy2(directory / 'matrix.json', automatic / 'matrix.json')
        self.directory = automatic
        try:
            self.readback(source_theme=False)
            self.browser()
            return dict(designSystemId=self.system_id, tenantId=self.tenant_id,
                        configurationCount=len(self.exported['components']), context=context)
        finally:
            self.directory = directory
            if self.pat_id:
                self.api('DELETE', '/api/settings/personal-access-tokens/' + self.pat_id)
                self.pat_id = self.pat = None

    def readback(self, source_theme=True):
        self.snapshot_ready = False
        self.snapshot = None
        self.exported = None
        from seed_readback import verify_theme, verify_configurations
        tokens = self.api('GET', self.ds + '/tokens?version=draft')
        values = self.api('GET', self.ds + f'/tenants/{self.tenant_id}/token-values?version=draft')
        (self.directory / 'theme-readback.json').write_text(json.dumps(dict(tokens=tokens, values=values), ensure_ascii=False))
        compatibility = self.api('GET', self.ds + '/compatibility?version=draft&limit=100')
        pages = [compatibility]
        while pages[-1].get('nextCursor'):
            query = urllib.parse.urlencode(dict(version='draft', limit=100, cursor=pages[-1]['nextCursor']))
            pages.append(self.api('GET', self.ds + '/compatibility?' + query))
        (self.directory / 'compatibility.json').write_text(json.dumps(pages, ensure_ascii=False, indent=2))
        blocking = [item for page in pages for item in page['items']
                    if item['severity'] == 'blocking' and item['location']['platform'] == 'compose']
        require(not blocking, f'Есть блокирующие проблемы совместимости Compose Core: {blocking[:2]}')
        self.exported = self.api('POST', self.ds + '/component-config/export?version=draft', {'platform': 'compose'})
        self.fetch()
        errors, results = [], {}
        for name, verify in (
            ('theme', lambda: verify_theme(ROOT / 'local-dev/design-system/theme', tokens, values,
                load(ROOT, load(ROOT, MANIFEST)['themeExceptions']['path']),
                config_strings(ROOT / 'local-dev/design-system/components'))),
            ('configurations', lambda: verify_configurations(ROOT / 'local-dev/design-system/components', self.snapshot / '.sdds/components')),
        ):
            if name == 'theme' and not source_theme:
                continue
            try:
                results[name] = verify()
            except SeedError as error:
                errors.append(str(error))
        (self.directory / 'readback-results.json').write_text(json.dumps(dict(results=results, errors=errors), ensure_ascii=False, indent=2))
        require(not errors, '; '.join(errors))
        (self.directory / 'export.json').write_text(json.dumps(self.exported, ensure_ascii=False, indent=2))
        return results

    def fetch(self):
        issued = self.api('POST', '/api/settings/personal-access-tokens', dict(name=self.platform + ' seed readback',
            scopes=['design-systems:read', 'tenants:read', 'tokens:read', 'components:read'], ttlSeconds=3600))
        self.pat_id, self.pat = issued['token']['id'], issued['secret']
        self.snapshot = self.directory / 'snapshot'
        self.snapshot.mkdir()
        cli = ROOT / 'frontend-kt/cli/build/install/cli-jvm/bin/dsbuilder'
        env = dict(self.env, DSBUILDER_API_URL=self.base, DSBUILDER_API_KEY=self.pat)
        cli_platform = 'react' if self.platform == 'web' else self.platform
        link = f'dsbuilder://projects/{self.project_id}/design-systems/{self.system_id}?version=draft&platform={cli_platform}'
        self.command('fetch', [cli, 'ds', 'fetch', '--design-system', link, '--platform', cli_platform,
                              '--destination', self.snapshot, '--to', self.snapshot / '.sdds/components'], env=env)
        self.snapshot_ready = True

    def browser(self):
        session = self.login()
        context = dict(projectId=self.project_id, designSystemId=self.system_id, tenantId=self.tenant_id, seedPlatform=self.platform)
        # Только окружение дочернего процесса, не файл с credentials.
        env = dict(self.env, DSB_SEED_GATEWAY=self.base, DSB_SEED_CONTEXT=json.dumps(context),
                   DSB_SEED_SESSION=json.dumps(session), DSB_SEED_PREVIEW=json.dumps(self.preview),
                   DSB_SEED_MATRIX=str(self.directory / 'matrix.json'), DSB_SEED_REPORT=str(self.directory))
        self.command('browser', ['node', 'scripts/check-compose-seed.mjs'], ROOT / 'js/apps/client', env, timeout=1800)

    def cleanup(self):
        if not self.started:
            return
        errors = []
        try:
            if self.pat_id:
                self.login()
                self.api('DELETE', '/api/settings/personal-access-tokens/' + self.pat_id)
        except Exception as error:
            errors.append(str(error))
        finally:
            self.pat = None
        try:
            self.command('docker-diagnostics', self.compose + ['logs', '--no-color', '--tail', '200'], timeout=60)
        except Exception as error:
            errors.append(str(error))
        finally:
            self.command('docker-cleanup', self.compose + ['down', '--volumes', '--remove-orphans'], timeout=120)
        self.command('docker-image-cleanup', ['docker', 'image', 'rm', self.project + ':test'], timeout=60)
        require(not errors, 'Ошибка очистки/диагностики: ' + '; '.join(errors))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--full', action='store_true', required=True)
    parser.add_argument('--report-dir', type=Path, default=ROOT / '.agent-workflow/validate-compose-seed/reports/full' / uuid.uuid4().hex[:12])
    args = parser.parse_args()
    run = Run(args.report_dir)
    try:
        data = run.stage('files', lambda: check(ROOT))
        run.report['data'] = data
        (run.directory / 'matrix.json').write_text(json.dumps(data['matrix'], ensure_ascii=False))
        for binary in ('docker', 'java', 'node', 'git'):
            require(shutil.which(binary), f'Обязательный инструмент отсутствует: {binary}')
        run.stage('infrastructure', run.start)
        run.stage('publication-and-import', run.seed)
        from seed_generation import generate
        from seed_negative_checks import negative_checks
        # После импорта независимые проверки собирают все ошибки, но итоговый статус остаётся failed.
        for name, operation in [('readback', run.readback),
                                ('negative-scenarios', lambda: negative_checks(run)),
                                ('generation', lambda: generate(run, load(ROOT, MANIFEST))),
                                ('browser', run.browser)]:
            if name == 'generation' and not getattr(run, 'snapshot_ready', False):
                run.report['stages'].append(dict(name=name, status='not-run', reason='Нет подтверждённого экспорта'))
                continue
            try:
                run.stage(name, operation)
            except Exception as error:
                print(f'[compose-seed] {name}: {error}', flush=True)
        if all(stage['status'] == 'passed' for stage in run.report['stages']):
            run.report['status'] = 'passed'
    except Exception as error:
        run.report['error'] = str(error)
        print(f'[compose-seed] ERROR: {error}', flush=True)
    finally:
        try:
            run.stage('cleanup', run.cleanup)
        except Exception as error:
            run.report['status'] = 'failed'
            run.report['cleanupError'] = str(error)
        done = {s['name'] for s in run.report['stages']}
        for stage in ('infrastructure', 'publication-and-import', 'readback', 'negative-scenarios', 'generation', 'browser'):
            if stage not in done:
                run.report['stages'].append(dict(name=stage, status='not-run'))
        write_report(run.report, run.directory)
    return 0 if run.report['status'] == 'passed' else 1


if __name__ == '__main__':
    sys.exit(main())
