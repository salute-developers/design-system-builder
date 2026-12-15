import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { chromium } from '@playwright/test';
import { accessToken, journalHead, login } from './builder.ts';
import { readParityOptions } from './options.ts';
import { readComponentResults, writeReport } from './report.ts';
import type { RunInfo } from './results.ts';

/** Сверяет журнал изменений дизайн-системы и собирает отчёт; изменённый журнал делает прогон ошибочным. */
export default async function globalTeardown(): Promise<void> {
    const options = readParityOptions();
    const run = JSON.parse(await readFile(path.join(options.outDir, 'run.json'), 'utf8')) as RunInfo;
    const browser = await chromium.launch({ channel: 'chrome' });
    let after: RunInfo['journalBefore'];
    try {
        const page = await browser.newPage();
        await login(page, options);
        after = await journalHead(options, await accessToken(page), run.designSystem);
    } finally {
        await browser.close();
    }
    const unchanged = after.total === run.journalBefore.total && after.first === run.journalBefore.first;
    const file = await writeReport(
        {
            run,
            finishedAt: new Date().toISOString(),
            journal: { unchanged, before: run.journalBefore, after },
            components: await readComponentResults(options.outDir),
        },
        options.outDir,
    );
    console.log(`Отчёт: ${file}`);
    if (!unchanged) {
        throw new Error(
            `Журнал изменений дизайн-системы изменился во время прогона (${run.journalBefore.total} → ${after.total}): ` +
                'отчёт описывает изменённую дизайн-систему',
        );
    }
}
