import assert from 'node:assert/strict';
import { readFile, writeFile, mkdir, appendFile, rm } from 'node:fs/promises';
import { resolve, join } from 'node:path';
import { pathToFileURL } from 'node:url';

export const workflowPath = '.github/workflows/test-web-e2e.yml';
export const readJSON = async (file) => JSON.parse((await readFile(file, 'utf8')).replace(/^\uFEFF/u, ''));
export const writeJSON = async (file, value) => writeFile(file, JSON.stringify(value, null, 2) + '\n');
export function positive(value, name) {
    assert(/^[1-9]\d*$/u.test(String(value)) && Number.isSafeInteger(Number(value)), `Некорректный ${name}`);
    return Number(value);
}
export function testIds(ids, allowEmpty = false) {
    assert(Array.isArray(ids) && (allowEmpty || ids.length > 0), 'Нет окончательно упавших тестов');
    assert(
        ids.every((id) => typeof id === 'string' && /^[a-f0-9]{20}-[a-f0-9]{20}$/u.test(id)),
        'Некорректные ID тестов',
    );
    assert(new Set(ids).size === ids.length, 'Повторяющиеся ID тестов');
    return [...ids].sort();
}
export function reportResults(report) {
    assert(report && Array.isArray(report.suites) && Array.isArray(report.errors), 'Нет полного JSON-отчёта');
    const counts = { passed: 0, failed: 0, flaky: 0, skipped: 0, interrupted: 0 };
    const failedTests = [];
    const allIds = [];
    function visit(suite) {
        for (const spec of suite.specs ?? []) {
            // Продуктовый набор имеет один Chromium project, без repeatEach.
            assert(spec.tests?.length === 1, 'Ожидался один project для каждого теста');
            const test = spec.tests[0];
            testIds([spec.id]);
            allIds.push(spec.id);
            assert(['expected', 'unexpected', 'flaky', 'skipped'].includes(test.status), 'Неизвестный результат');
            const last = test.results?.at(-1);
            if (last?.status === 'interrupted') counts.interrupted++;
            else if (test.status === 'unexpected') {
                assert(last && ['failed', 'timedOut', 'passed'].includes(last.status), 'Падение без результата');
                counts.failed++;
                failedTests.push(spec.id);
            } else counts[{ expected: 'passed', flaky: 'flaky', skipped: 'skipped' }[test.status]]++;
        }
        for (const child of suite.suites ?? []) visit(child);
    }
    for (const suite of report.suites) visit(suite);
    testIds(allIds);
    return { counts, failedTests: testIds(failedTests, true), allIds, globalErrors: report.errors.length };
}
export function validateManifest(manifest, report, run, repository) {
    assert(manifest?.schemaVersion === 1, 'Неизвестная версия manifest');
    assert(manifest.repository === repository && run.repository?.full_name === repository, 'Другой repository');
    assert(manifest.workflow === workflowPath && run.path === workflowPath, 'Другой workflow');
    assert(run.event === 'workflow_dispatch' && run.status === 'completed', 'Попытка не завершена');
    assert(manifest.runId === run.id && manifest.attempt === run.run_attempt, 'Другая попытка запуска');
    assert(/^[a-f0-9]{40}$/u.test(manifest.testedSha), 'Некорректный SHA');
    assert(/^\d+\.\d+\.\d+$/u.test(manifest.playwrightVersion), 'Некорректная версия Playwright');
    assert(report.config?.version === manifest.playwrightVersion, 'Версия JSON и manifest не совпадает');
    const results = reportResults(report);
    assert.deepEqual(testIds(manifest.failedTests, true), results.failedTests, 'JSON и manifest расходятся');
    assert(results.counts.interrupted === 0, 'Прогон был прерван');
    assert(results.globalErrors === 0, 'Прогон содержит общие ошибки: нужен полный запуск');
    assert(['full', 'failed'].includes(manifest.mode), 'Неизвестный режим manifest');
    if (manifest.mode === 'full') {
        assert(manifest.source === null, 'Полный прогон имеет источник повтора');
        assert(manifest.testedSha === run.head_sha, 'SHA полного прогона не совпадает с GitHub');
    } else {
        positive(manifest.source?.runId, 'source run');
        positive(manifest.source?.attempt, 'source attempt');
    }
    return manifest;
}
export function validateDiscovery(ids, selected, version) {
    const discovered = testIds(ids);
    assert(selected.playwrightVersion === version, 'Версия Playwright изменилась');
    const failed = testIds(selected.failedTests);
    assert(
        failed.every((id) => discovered.includes(id)),
        'Упавший ID отсутствует в текущем discovery',
    );
    return failed;
}
export function redact(value) {
    return value
        .replace(/\beyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\b/gu, '[redacted-jwt]')
        .replace(/(Bearer\s+)[^\s"'<>]+/giu, '$1[redacted]')
        .replace(
            /((?:access_token|refresh_token|client_secret|password)["']?\s*[:=]\s*["']?)[^\s"'&,}]+/giu,
            '$1[redacted]',
        );
}
export async function finalize(directory, version) {
    const input = await readJSON(join(directory, 'input.json'));
    await rm(join(directory, 'rerun'), { recursive: true, force: true });
    let summary = { note: 'Тесты не запускались либо JSON-отчёт неполон' };
    try {
        const report = await readJSON(join(directory, 'product-report.json'));
        const results = reportResults(report);
        assert(report.config.version === version, 'Версия отчёта изменилась');
        assert(['full', 'failed'].includes(input.mode), 'Unknown run mode');
        const expected =
            input.mode === 'full'
                ? await readJSON(join(directory, 'discovery.json'))
                : (await readJSON(join(directory, 'filter.json'))).failedTests;
        assert.deepEqual(testIds(results.allIds), testIds(expected), 'Executed test IDs differ from selection');
        summary = results;
        if (!results.counts.interrupted && !results.globalErrors) {
            const manifest = {
                schemaVersion: 1,
                ...input,
                playwrightVersion: version,
                failedTests: results.failedTests,
            };
            await mkdir(join(directory, 'rerun'), { recursive: true });
            await writeJSON(join(directory, 'rerun/rerun-manifest.json'), manifest);
            await writeJSON(join(directory, 'rerun/product-report.json'), report);
        }
    } catch (error) {
        summary = { note: `Нет пригодного отчёта: ${error.message}` };
    }
    const status = await readFile(join(directory, 'status.txt'), 'utf8').catch(() => 'Основной шаг не завершился');
    const cleanup = await readFile(join(directory, 'cleanup.txt'), 'utf8').catch(() => 'Очистка ещё не подтверждена');
    const timings = await readFile(join(directory, 'timings.tsv'), 'utf8').catch(() => '');
    const lines = [
        '## Product UI E2E',
        `Коммит: \`${input.testedSha}\``,
        `Режим: \`${input.mode}\``,
        `Источник: ${input.source ? `${input.source.runId}, попытка ${input.source.attempt}` : 'полный прогон'}`,
        summary.counts
            ? Object.entries(summary.counts)
                  .map(([k, v]) => `${k}: **${v}**`)
                  .join(' · ')
            : summary.note,
        `Основной результат: ${status.trim()}`,
        `Очистка: ${cleanup.trim()}`,
        '',
        'Этап / секунды / exit code:',
        '```',
        timings.trim(),
        '```',
        `Артефакты: [страница запуска](https://github.com/${input.repository}/actions/runs/${input.runId})`,
    ];
    await writeFile(join(directory, 'summary.md'), lines.join('\n\n') + '\n');
    if (process.env.GITHUB_STEP_SUMMARY) await appendFile(process.env.GITHUB_STEP_SUMMARY, lines.join('\n\n') + '\n');
    assert(
        status.trim() !== '0' ||
            (summary.counts &&
                summary.globalErrors === 0 &&
                summary.counts.failed === 0 &&
                summary.counts.interrupted === 0),
        'Успех процесса не подтверждён полным отчётом',
    );
}
async function main([command, directory, argument]) {
    if (command === 'redact') {
        await writeFile(argument, redact(await readFile(directory, 'utf8')));
    } else if (command === 'finalize') await finalize(directory, argument);
    else if (command === 'select') {
        const selected = await readJSON(join(directory, 'source-manifest.json'));
        const ids = await readJSON(join(directory, 'discovery.json'));
        const failed = validateDiscovery(ids, selected, argument);
        await writeJSON(join(directory, 'filter.json'), { status: 'failed', failedTests: failed });
    } else throw new Error('Неизвестная команда results');
}
if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
    main(process.argv.slice(2)).catch((error) => {
        console.error(redact(error.message));
        process.exitCode = 1;
    });
}
