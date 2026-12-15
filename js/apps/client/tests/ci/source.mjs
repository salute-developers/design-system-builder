import assert from 'node:assert/strict';
import { mkdir, writeFile, appendFile, rm } from 'node:fs/promises';
import { execFileSync } from 'node:child_process';
import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import { positive, testIds, validateManifest, reportResults, writeJSON, workflowPath, redact } from './results.mjs';

export function dispatchInput(env) {
    const mode = env.E2E_MODE || 'full';
    assert(['full', 'failed'].includes(mode), 'Выберите full или failed');
    const runId = env.E2E_SOURCE_RUN_ID?.trim();
    const attempt = env.E2E_SOURCE_ATTEMPT?.trim();
    if (mode === 'full') assert(!runId && !attempt, 'Полный прогон не принимает источник повтора');
    else positive(runId, 'source_run_id');
    if (attempt) positive(attempt, 'source_run_attempt');
    return { mode, sourceRunId: runId ? Number(runId) : null, sourceAttempt: attempt ? Number(attempt) : null };
}
export async function resolveSource(options, api, artifact) {
    const visited = new Set();
    async function readAttempt(id, attempt) {
        const latest = await api(`/actions/runs/${positive(id, 'run ID')}`);
        assert(
            latest.repository?.full_name === options.repository && latest.path === workflowPath,
            'Источник другого workflow/repository',
        );
        let number = attempt ?? latest.run_attempt;
        let run;
        while (number > 0) {
            run = await api(`/actions/runs/${id}/attempts/${number}`);
            if (run.status === 'completed' || attempt) break;
            number--;
        }
        assert(run?.status === 'completed', 'Нет завершённой попытки источника');
        assert(run.workflow_id === options.workflowId, 'Источник другого workflow');
        const key = `${id}/${number}`;
        assert(!visited.has(key) && visited.size < 20, 'Цикл или слишком длинная цепочка повторов');
        visited.add(key);
        const { manifest, report } = await artifact(id, number);
        validateManifest(manifest, report, run, options.repository);
        if (manifest.mode === 'failed') {
            const parent = await readAttempt(manifest.source.runId, manifest.source.attempt);
            assert(
                manifest.testedSha === parent.testedSha && manifest.playwrightVersion === parent.playwrightVersion,
                'Коммит или версия цепочки изменились',
            );
            assert.deepEqual(
                testIds(reportResults(report).allIds),
                testIds(parent.failedTests),
                'Выборочный прогон исполнил другую выборку',
            );
        }
        return manifest;
    }
    const selected = await readAttempt(options.sourceRunId, options.sourceAttempt);
    testIds(selected.failedTests);
    return selected;
}
function githubClient(repository, token) {
    assert(/^[\w.-]+\/[\w.-]+$/u.test(repository), 'Некорректный repository');
    assert(token, 'Для чтения источника нужен GH_TOKEN с actions:read');
    return async (path, binary = false) => {
        const response = await fetch(`https://api.github.com/repos/${repository}${path}`, {
            headers: {
                Authorization: `Bearer ${token}`,
                Accept: 'application/vnd.github+json',
                'X-GitHub-Api-Version': '2022-11-28',
            },
            signal: AbortSignal.timeout(60_000),
            redirect: binary ? 'manual' : 'error',
        });
        if (binary) {
            assert(response.status === 302, `Скачивание артефакта: HTTP ${response.status}`);
            const location = new URL(response.headers.get('location'));
            assert(location.protocol === 'https:', 'Небезопасный адрес артефакта');
            const archive = await fetch(location, { signal: AbortSignal.timeout(60_000) });
            assert(archive.ok, `Архив: HTTP ${archive.status}`);
            assert(Number(archive.headers.get('content-length') ?? 0) < 32_000_000, 'Артефакт слишком большой');
            const data = Buffer.from(await archive.arrayBuffer());
            assert(data.length < 32_000_000, 'Артефакт слишком большой');
            return data;
        }
        assert(response.ok, `GitHub ${path}: HTTP ${response.status}`);
        return response.json();
    };
}
async function main(directory) {
    await mkdir(directory, { recursive: true });
    const options = dispatchInput(process.env);
    const repository = process.env.GITHUB_REPOSITORY;
    const runId = positive(process.env.GITHUB_RUN_ID, 'GITHUB_RUN_ID');
    const attempt = positive(process.env.GITHUB_RUN_ATTEMPT, 'GITHUB_RUN_ATTEMPT');
    let testedSha = process.env.GITHUB_SHA;
    let source = null;
    if (options.mode === 'failed') {
        const api = githubClient(repository, process.env.GH_TOKEN);
        const current = await api(`/actions/runs/${runId}`);
        const artifact = async (id, number) => {
            let found;
            for (let page = 1; page <= 20; page++) {
                const list = await api(`/actions/runs/${id}/artifacts?per_page=100&page=${page}`);
                found = list.artifacts.find((item) => item.name === `e2e-rerun-${number}` && !item.expired);
                if (found || list.artifacts.length < 100) break;
            }
            assert(found, `Нет артефакта e2e-rerun-${number} у запуска ${id}; выполните полный прогон`);
            const archive = join(directory, `source-${id}-${number}.zip`);
            try {
                await writeFile(archive, await api(`/actions/artifacts/${found.id}/zip`, true));
                // Читаются только два именованных JSON, архив не распаковывается в checkout.
                const read = (file) =>
                    JSON.parse(
                        execFileSync('unzip', ['-p', archive, file], { encoding: 'utf8', maxBuffer: 32_000_000 }),
                    );
                return { manifest: read('rerun-manifest.json'), report: read('product-report.json') };
            } finally {
                await rm(archive, { force: true });
            }
        };
        const selected = await resolveSource(
            { ...options, repository, workflowId: current.workflow_id },
            api,
            artifact,
        );
        testedSha = selected.testedSha;
        source = { runId: selected.runId, attempt: selected.attempt };
        await writeJSON(join(directory, 'source-manifest.json'), selected);
    }
    assert(/^[a-f0-9]{40}$/u.test(testedSha), 'Некорректный SHA выбранного коммита');
    await writeJSON(join(directory, 'input.json'), {
        repository,
        workflow: workflowPath,
        runId,
        attempt,
        mode: options.mode,
        testedSha,
        source,
    });
    if (process.env.GITHUB_OUTPUT) await appendFile(process.env.GITHUB_OUTPUT, `sha=${testedSha}\n`);
}
if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
    main(resolve(process.argv[2])).catch((error) => {
        console.error(redact(error.message));
        process.exitCode = 1;
    });
}
