// Проверка жизненного цикла Bash на Linux с контролируемыми командами вместо приложения.
import assert from 'node:assert/strict';
import { mkdtemp, mkdir, writeFile, readFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawn, execFileSync } from 'node:child_process';
import { writeJSON, readJSON } from './results.mjs';

assert(process.platform === 'linux', 'Эта проверка требует Linux');
const here = dirname(fileURLToPath(import.meta.url));
const temporary = await mkdtemp(join(tmpdir(), 'dsb-ci-control-'));
const root = join(temporary, 'app');
const bin = join(temporary, 'bin');
const client = join(root, 'js/apps/client');
const sha = 'a'.repeat(40);
const ids = ['a'.repeat(20) + '-' + 'b'.repeat(20), 'c'.repeat(20) + '-' + 'd'.repeat(20)];
const script = async (file, content) => {
    await mkdir(dirname(file), { recursive: true });
    await writeFile(file, content, { mode: 0o755 });
};
try {
    await mkdir(bin);
    await mkdir(join(client, 'node_modules/playwright'), { recursive: true });
    await writeJSON(join(client, 'node_modules/playwright/package.json'), { version: '1.64.0' });
    await script(
        join(client, 'scripts/e2e.mjs'),
        `import {writeFileSync} from 'node:fs'; writeFileSync(process.env.E2E_DISCOVERY_FILE, JSON.stringify(${JSON.stringify(ids)}));`,
    );
    await script(join(bin, 'git'), `#!/bin/bash\necho ${sha}\n`);
    await script(
        join(bin, 'node'),
        `#!/bin/bash\nif [[ "$1" == */stack.mjs && ( "$2" == ports || "$2" == ready ) ]]; then exit 0; fi\nexec '${process.execPath}' "$@"\n`,
    );
    const config = {
        name: 'dsb-e2e-901-1',
        services: {
            backend: {
                image: 'dsb-e2e-901-1:test',
                environment: {
                    DS_DATABASE_URL: 'jdbc:postgresql://ds-db:5432/ds_registry',
                    PROJECTS_DATABASE_URL: 'jdbc:postgresql://projects-db:5432/projects_service',
                    DOCUMENTATION_DATABASE_URL: 'jdbc:postgresql://documentation-db:5432/documentation_service',
                    KEYCLOAK_JWKS_URL: 'http://keycloak:8080/realms/dsbuilder/protocol/openid-connect/certs',
                    PROJECTS_IDENTITY_KEYCLOAK_BASE_URL: 'http://keycloak:8080',
                    DS_PLUGIN_S3_ENDPOINT: 'http://minio:9000',
                    DOCUMENTATION_S3_ENDPOINT: 'http://minio:9000',
                    KEYCLOAK_ISSUER: 'http://localhost:8080/realms/dsbuilder',
                    BACKEND_PUBLIC_URL: 'http://localhost:8080',
                    DS_PLUGIN_PUBLIC_BASE_URL: 'http://localhost:9000/compose-preview',
                    DS_WEB_PLUGIN_PUBLIC_BASE_URL: 'http://localhost:9000/web-preview',
                    AI_ENABLED: 'false',
                },
            },
            'projects-db': {},
            'ds-db': {},
            'documentation-db': {},
            keycloak: {},
            minio: {},
            'minio-init': {},
        },
        volumes: {},
        networks: {},
    };
    await writeJSON(join(temporary, 'compose.json'), config);
    await script(
        join(bin, 'docker'),
        `#!/bin/bash
printf '%s\\n' "$*" >> "$CONTROL_LOG"
if [[ "$*" == *'config --format json'* ]]; then cat "$CONTROL_CONFIG"; exit 0; fi
if [[ "$*" == *'logs --no-color'* && "\${CONTROL_DIAGNOSTIC_FAIL:-}" == 1 ]]; then exit 23; fi
if [[ "$*" == *'down --volumes'* && "\${CONTROL_CLEANUP_FAIL:-}" == 1 ]]; then exit 17; fi
if [[ "$*" == 'image inspect '* ]]; then exit 1; fi
`,
    );
    for (const name of [
        'frontend-kt/gradlew',
        'backend-kt/gradlew',
        'backend-kt/bootstrap-base.sh',
        'publish-preview-plugin.sh',
        'publish-local-icons.sh',
    ]) {
        await script(join(root, name), '#!/bin/bash\nprintf "%s %s\\n" "$0" "$*" >> "$CONTROL_LOG"\n');
    }
    await script(
        join(root, 'setup-local.sh'),
        `#!/bin/bash
printf 'backend-setup\\n' >> "$CONTROL_LOG"
if [[ "\${CONTROL_SETUP_FAIL:-}" == 1 ]]; then exit 42; fi
if [[ "\${CONTROL_WAIT:-}" == 1 ]]; then sleep 30; fi
`,
    );
    for (const name of ['compose-preview/preview-compose-plugin.zip', 'web-preview/preview-web-plugin.zip']) {
        await script(join(root, 'local-dev', name), 'control artifact');
    }
    await script(
        join(bin, 'npm'),
        `#!/bin/bash\nexec '${process.execPath}' '${join(temporary, 'fake-test.mjs')}' "$@"\n`,
    );
    await script(
        join(temporary, 'fake-test.mjs'),
        `
import {mkdirSync,writeFileSync,readFileSync,appendFileSync} from 'node:fs';
const ids=${JSON.stringify(ids)};
appendFileSync(process.env.CONTROL_LOG, 'npm '+process.argv.slice(2).join(' ')+'\\n');
const retry=process.argv.includes('--last-failed');
const selected=retry?JSON.parse(readFileSync(process.env.PLAYWRIGHT_LAST_RUN_OUTPUT_FILE)).failedTests:ids;
const failure=process.env.CONTROL_TEST_FAIL==='1';
const report={config:{version:'1.64.0'},errors:[],suites:[{specs:selected.map((id,n)=>({id,tests:[{status:failure&&n===0?'unexpected':n===1?'flaky':'expected',results:[{status:failure&&n===0?'failed':'passed'}]}]}))}]};
mkdirSync('test-results',{recursive:true});
writeFileSync('test-results/product-report.json',JSON.stringify(report));
process.exitCode=failure?1:0;
`,
    );
    let sequence = 0;
    async function runCase(name, flags = {}, mode = 'full', source) {
        const out = join(temporary, name);
        await mkdir(out);
        await writeJSON(join(out, 'input.json'), {
            repository: 'owner/repo',
            workflow: '.github/workflows/test-web-e2e.yml',
            runId: 901,
            attempt: 1,
            testedSha: sha,
            mode,
            source: null,
        });
        if (source) await writeJSON(join(out, 'source-manifest.json'), source);
        // Отчёты каждого контрольного запуска также должны начинаться с чистого состояния.
        await rm(join(client, 'test-results'), { recursive: true, force: true });
        const log = join(out, 'calls.log');
        await writeFile(log, '');
        const env = {
            ...process.env,
            PATH: `${bin}:${process.env.PATH}`,
            E2E_RUN_ID: '901',
            E2E_RUN_ATTEMPT: '1',
            CONTROL_LOG: log,
            CONTROL_CONFIG: join(temporary, 'compose.json'),
            ...flags,
        };
        const child = spawn('bash', [join(here, 'run.sh'), mode, root, out], { env, stdio: 'pipe' });
        let output = '';
        child.stdout.on('data', (data) => {
            output += data;
        });
        child.stderr.on('data', (data) => {
            output += data;
        });
        if (flags.CONTROL_WAIT) {
            for (let n = 0; n < 100; n++) {
                if ((await readFile(log, 'utf8')).includes('backend-setup')) break;
                await new Promise((accept) => setTimeout(accept, 50));
            }
            child.kill('SIGTERM');
        }
        const code = await new Promise((accept) => {
            child.on('exit', accept);
            child.on('error', (error) => {
                throw error;
            });
        });
        assert(output.includes('[e2e-ci]'), output);
        const calls = await readFile(log, 'utf8');
        assert(calls.includes('down --volumes --remove-orphans'), output);
        assert(!calls.includes('system prune'), calls);
        assert(calls.indexOf('logs --no-color') < calls.indexOf('down --volumes'), calls);
        sequence++;
        console.log(`Проверен ${name}: exit ${code}`);
        return { code, out, calls };
    }
    const partial = await runCase('partial-start', { CONTROL_SETUP_FAIL: '1' });
    assert.equal(partial.code, 42);
    assert.equal((await readFile(join(partial.out, 'cleanup.txt'), 'utf8')).trim(), 'passed');
    assert(!partial.calls.includes('npm run test:e2e'));
    const failure = await runCase('test-failure', { CONTROL_TEST_FAIL: '1', CONTROL_DIAGNOSTIC_FAIL: '1' });
    assert.equal(failure.code, 1);
    const manifest = await readJSON(join(failure.out, 'rerun/rerun-manifest.json'));
    assert.deepEqual(manifest.failedTests, [ids[0]]);
    const replay = await runCase('selected-replay', {}, 'failed', manifest);
    assert.equal(replay.code, 0);
    assert(replay.calls.includes('--workers=1 --retries=1 --last-failed'));
    const data = await readJSON(join(replay.out, 'product-report.json'));
    assert.deepEqual(
        data.suites[0].specs.map((s) => s.id),
        [ids[0]],
    );
    const cleanupFailure = await runCase('cleanup-failure', { CONTROL_CLEANUP_FAIL: '1' });
    assert.equal(cleanupFailure.code, 1);
    assert.equal((await readFile(join(cleanupFailure.out, 'cleanup.txt'), 'utf8')).trim(), 'failed');
    const cancellation = await runCase('cancelled', { CONTROL_WAIT: '1' });
    assert.equal(cancellation.code, 143);
    const success = await runCase('clean-repeat');
    assert.equal(success.code, 0);
    console.log(`Жизненный цикл: ${sequence} проверок прошли`);
} finally {
    await rm(temporary, { recursive: true, force: true });
}
