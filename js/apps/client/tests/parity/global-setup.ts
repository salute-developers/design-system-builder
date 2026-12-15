import { mkdir, readFile, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { chromium } from '@playwright/test';
import { accessToken, journalHead, login, resolveDesignSystem } from './builder.ts';
import { readParityOptions } from './options.ts';
import type { RunInfo } from './results.ts';
import { loadStoryIndex } from './storybook.ts';

/** Версия ядра, на которой собран Storybook, по исходникам plasma (приближение: сборка могла быть с другого коммита). */
async function storybookCoreVersion(plasmaDir: string | undefined): Promise<string> {
    if (!plasmaDir) return 'неизвестна (не задан путь к plasma)';
    try {
        const file = path.join(plasmaDir, 'packages/plasma-new-hope/package.json');
        const { version } = JSON.parse(await readFile(file, 'utf8')) as { version?: string };
        return version ? `${version} (по исходникам plasma)` : 'неизвестна';
    } catch {
        return 'неизвестна (нет packages/plasma-new-hope в plasma)';
    }
}

/** Вход, поиск дизайн-системы, голова журнала и проверка Storybook до запуска сравнения. */
export default async function globalSetup(): Promise<void> {
    const options = readParityOptions();
    await mkdir(path.join(options.outDir, '.auth'), { recursive: true });
    await loadStoryIndex(options.storybookUrl);
    const browser = await chromium.launch({ channel: 'chrome' });
    try {
        const context = await browser.newContext();
        const page = await context.newPage();
        await login(page, options);
        const token = await accessToken(page);
        const designSystem = await resolveDesignSystem(options, token);
        const journalBefore = await journalHead(options, token, designSystem);
        await context.storageState({ path: path.join(options.outDir, '.auth', 'state.json') });
        const run: RunInfo = {
            startedAt: new Date().toISOString(),
            designSystem,
            journalBefore,
            storybookUrl: options.storybookUrl,
            storybookCoreVersion: await storybookCoreVersion(options.plasmaDir),
            components: options.components,
            themes: options.themes,
            full: options.full,
            pixelThreshold: options.pixelThreshold,
        };
        await writeFile(path.join(options.outDir, 'run.json'), JSON.stringify(run, null, 2));
    } finally {
        await browser.close();
    }
}
