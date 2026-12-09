// Реальный Docker: очистка частично созданного проекта, без занятых портов/приложения.
import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { mkdtemp, writeFile, readFile, rm } from 'node:fs/promises';
import { join, resolve, dirname } from 'node:path';
import { tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';

assert(process.platform === 'linux', 'Требуется Linux с Docker');
const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(process.argv[2] ?? join(here, '../../../../..'));
const directory = await mkdtemp(join(tmpdir(), 'dsb-docker-control-'));
const id = String(Date.now());
const project = `dsb-e2e-${id}-1`;
const network = `${project}_default`;
const volume = `${project}_monolith_ds_db_data`;
const container = `${project}-backend-1`;
const foreign = `dsb-control-foreign-${id}`;
const docker = (...args) => execFileSync('docker', args, { encoding: 'utf8', timeout: 30_000 });
try {
    docker('image', 'inspect', 'postgres:16-alpine');
    docker(
        'volume',
        'create',
        '--label',
        `com.docker.compose.project=${project}`,
        '--label',
        'com.docker.compose.volume=monolith_ds_db_data',
        volume,
    );
    docker(
        'network',
        'create',
        '--label',
        `com.docker.compose.project=${project}`,
        '--label',
        'com.docker.compose.network=default',
        network,
    );
    docker('volume', 'create', foreign);
    docker(
        'create',
        '--name',
        container,
        '--label',
        `com.docker.compose.project=${project}`,
        '--label',
        'com.docker.compose.service=backend',
        '--label',
        'com.docker.compose.config-hash=control',
        '--label',
        'com.docker.compose.oneoff=False',
        '--network',
        network,
        '--mount',
        `type=volume,source=${volume},target=/control`,
        'postgres:16-alpine',
        '/bin/sh',
        '-c',
        'echo retained-control-log',
    );
    docker('start', '-a', container);
    await writeFile(join(directory, 'stack-owned.txt'), project + '\n');
    for (let iteration = 0; iteration < 2; iteration++) {
        const result = spawnSync('bash', [join(here, 'run.sh'), 'cleanup', root, directory], {
            env: { ...process.env, E2E_RUN_ID: id, E2E_RUN_ATTEMPT: '1' },
            encoding: 'utf8',
            timeout: 240_000,
        });
        assert.equal(result.status, 0, result.stderr + result.stdout);
        assert.equal((await readFile(join(directory, 'cleanup.txt'), 'utf8')).trim(), 'passed');
        for (const [kind, name] of [
            ['container', container],
            ['network', network],
            ['volume', volume],
        ]) {
            assert.notEqual(
                spawnSync('docker', [kind, 'inspect', name], { stdio: 'ignore' }).status,
                0,
                `${kind} остался`,
            );
        }
        docker('volume', 'inspect', foreign);
        assert(
            (await readFile(join(directory, 'services.log'), 'utf8')).includes('retained-control-log'),
            'Исходные логи потеряны после cleanup',
        );
    }
    console.log('Docker: контейнер, сеть и volume удалены; чужой volume сохранён; повторная очистка прошла');
} finally {
    // Только точные имена ресурсов, созданных этой проверкой.
    spawnSync('docker', ['rm', '-f', container], { stdio: 'ignore' });
    spawnSync('docker', ['network', 'rm', network], { stdio: 'ignore' });
    spawnSync('docker', ['volume', 'rm', volume, foreign], { stdio: 'ignore' });
    await rm(directory, { recursive: true, force: true });
}
