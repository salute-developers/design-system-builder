import { mkdir, readFile, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { test } from '@playwright/test';
import type { Locator, Page } from '@playwright/test';
import { BuilderEditor, installPreviewListeners, PLUGIN_SCOPE } from './builder.ts';
import {
    capture,
    DOCUMENT_SCOPE,
    documentBackground,
    enterState,
    leaveState,
    markOverlay,
    markRoot,
    MARKED_OVERLAY,
    MARKED_ROOT,
    prepare,
    readThemeVariables,
    visibleArea,
} from './capture.ts';
import { compareCaptures, loadVariableMap, themePair } from './compare.ts';
import type { Capture, PointComparison } from './compare.ts';
import { componentConfigs, withDefaults } from './components.ts';
import type { ResolvedParityConfig, Scope } from './components.ts';
import { mapPair } from './mapping.ts';
import { buildMatrix } from './matrix.ts';
import { readParityOptions } from './options.ts';
import { combineStatus, overlayMissing, overlayResult } from './overlay.ts';
import type { OverlayResult } from './overlay.ts';
import type { ComponentResult, PairResult, PointResult, RunInfo, ScenarioResult, ThemeDiff } from './results.ts';
import { loadStoryIndex, STORYBOOK_SCOPE, StorybookStory } from './storybook.ts';
import type { Finding, MatrixPoint } from './types.ts';

const options = readParityOptions();
const STORYBOOK_FONT = 'SB Sans Text';
const STORYBOOK_WIDTH = 900;

test.describe.configure({ mode: 'parallel' });

for (const component of options.components) {
    test(component, async ({ browser }) => {
        test.setTimeout(0);
        const started = Date.now();
        const run = JSON.parse(await readFile(path.join(options.outDir, 'run.json'), 'utf8')) as RunInfo;
        const config = componentConfigs[component];
        const write = async (result: ComponentResult) => {
            await mkdir(path.join(options.outDir, 'components'), { recursive: true });
            await writeFile(path.join(options.outDir, 'components', `${component}.json`), JSON.stringify(result, null, 2));
        };
        if (!config) {
            await write({
                component,
                status: 'unmatched',
                durationMs: 0,
                findings: [{ kind: 'unmatched-component', component, subject: component, detail: 'Нет конфигурации сравнения (components.ts)' }],
                pairs: [],
                themeDiffs: [],
            });
            return;
        }
        const context = await browser.newContext({
            storageState: path.join(options.outDir, '.auth', 'state.json'),
            viewport: { width: 1600, height: 1000 },
            deviceScaleFactor: 1,
            reducedMotion: 'reduce',
        });
        await installPreviewListeners(context);
        const storybookPage = await context.newPage();
        // Типографика sdds-serv адаптивная: шире 960px Storybook берёт крупную ступень, а превью билдера всегда
        // показывает значения темы без медиазапросов (мелкую ступень). Окно уже 960px сравнивает одну ступень.
        await storybookPage.setViewportSize({ width: STORYBOOK_WIDTH, height: 1000 });
        const builderPage = await context.newPage();
        try {
            await write(await compareComponent(component, withDefaults(config, MARKED_ROOT), run, storybookPage, builderPage, started));
        } catch (error) {
            await write({
                component,
                status: 'error',
                error: error instanceof Error ? error.message : String(error),
                durationMs: Date.now() - started,
                findings: [],
                pairs: [],
                themeDiffs: [],
            });
            throw error;
        } finally {
            await context.close();
        }
    });
}

async function compareComponent(
    component: string,
    config: ResolvedParityConfig,
    run: RunInfo,
    storybookPage: Page,
    builderPage: Page,
    started: number,
): Promise<ComponentResult> {
    const index = await loadStoryIndex(options.storybookUrl);
    // Компонент без своей истории (часть другого, например TabItem в Tabs) сравнивается только по парам из конфигурации.
    const ownStories = [...index].filter(([, title]) => title.split('/').pop() === component).map(([id]) => id);
    const componentStories = ownStories.length ? ownStories : config.pairs.map((pair) => pair.storybook).filter((id) => index.has(id));
    const findings: Finding[] = [];
    if (!componentStories.length) {
        return {
            component,
            status: 'unmatched',
            durationMs: Date.now() - started,
            findings: [{ kind: 'unmatched-component', component, subject: component, detail: 'В Storybook нет историй компонента' }],
            pairs: [],
            themeDiffs: [],
        };
    }
    for (const id of componentStories.filter((id) => !config.pairs.some((pair) => pair.storybook === id))) {
        findings.push({ kind: 'unpaired-story', component, subject: id, detail: 'История Storybook без пары' });
    }

    const storybook = new StorybookStory(storybookPage, options.storybookUrl);
    const builder = new BuilderEditor(builderPage, options, run.designSystem);
    await builder.open(component);
    const info = await builder.pluginInfo();
    const variableMap = await loadVariableMap(options.plasmaDir, component, info.params[component] ?? []);
    const pluginStories = (await builder.model()).stories;
    for (const story of pluginStories.filter((name) => !config.pairs.some((pair) => pair.plugin === name))) {
        findings.push({ kind: 'unpaired-story', component, subject: story, detail: 'Story плагина без пары' });
    }

    const pairs: PairResult[] = [];
    const themeDiffs: ThemeDiff[] = [];
    const imageDir = path.join(options.outDir, 'img', component);
    await mkdir(imageDir, { recursive: true });
    let imageIndex = 0;
    const saveImages = async (left: Capture, right: Capture, comparison: PointComparison) => {
        imageIndex += 1;
        const name = String(imageIndex).padStart(4, '0');
        const files = { storybook: `${name}-storybook.png`, builder: `${name}-builder.png`, diff: `${name}-diff.png` };
        await writeFile(path.join(imageDir, files.storybook), left.png);
        await writeFile(path.join(imageDir, files.builder), right.png);
        if (comparison.diffPng) await writeFile(path.join(imageDir, files.diff), comparison.diffPng);
        const rel = (file: string) => `img/${component}/${file}`;
        return {
            storybook: rel(files.storybook),
            builder: rel(files.builder),
            ...(comparison.diffPng ? { diff: rel(files.diff) } : {}),
        };
    };
    const strip = (comparison: PointComparison): Omit<PointComparison, 'diffPng'> => {
        const { diffPng, ...rest } = comparison;
        void diffPng;
        return rest;
    };

    for (const pair of config.pairs) {
        if (!index.has(pair.storybook)) {
            findings.push({ kind: 'unpaired-story', component, subject: pair.storybook, detail: 'Истории из таблицы пар нет в Storybook' });
            continue;
        }
        if (pluginStories.length && !pluginStories.includes(pair.plugin)) {
            findings.push({ kind: 'unpaired-story', component, subject: pair.plugin, detail: 'Story из таблицы пар нет в плагине' });
            continue;
        }
        const meta = await storybook.open(pair.storybook, config.args);
        // Плагин монтирует story до того, как билдер получил закреплённые аргументы слоя: после первой точки пары
        // фрейм перезагружается, чтобы слой открылся с монтирования, как в Storybook.
        let remounted = !config.overlay;
        await builder.selectStory(pair.plugin);
        const model = await builder.model();
        const mapping = mapPair(component, meta, model, pair.plugin, config.args);
        const matrix = buildMatrix(mapping, config.primaryVariations, options.full, config.states);
        findings.push(...mapping.findings, ...matrix.findings);
        const points: PointResult[] = [];
        const scenarios: ScenarioResult[] = [];
        const prefixes = [config.variablePrefix];

        for (const theme of options.themes) {
            await storybook.setTheme(theme);
            await builder.setTheme(theme);
            if (!(await storybook.fontLoaded(STORYBOOK_FONT))) {
                throw new Error(`В Storybook не загрузилось начертание «${STORYBOOK_FONT}»`);
            }
            const background = await documentBackground(storybookPage);
            let themePairs = new Set<string>();
            let themeChecked = false;

            const render = async (point: MatrixPoint) => {
                await storybook.setArgs(point.args);
                await builder.applyPoint(point, mapping);
                if (!remounted) {
                    // Флаг — только после удачной перезагрузки: при ошибке следующая точка пары попробует снова.
                    await builder.remount();
                    remounted = true;
                }
                if (config.marked) {
                    const [left, right] = await Promise.all([
                        markRoot(storybookPage, STORYBOOK_SCOPE, config.variablePrefix),
                        markRoot(builder.frame(), PLUGIN_SCOPE, config.variablePrefix),
                    ]);
                    if (!left || !right) {
                        throw new Error(`Корень по переменным «${config.variablePrefix}*» не найден: ${left ? '' : 'Storybook '}${right ? '' : 'билдер'}`.trim());
                    }
                }
                await prepare(storybookPage, STORYBOOK_SCOPE, config.root, config.containerWidth, background);
                const original = await prepare(builder.frame(), PLUGIN_SCOPE, config.root, config.containerWidth, background);
                if (!themeChecked) {
                    themeChecked = true;
                    if (original !== background) themeDiffs.push({ theme, name: 'фон поверхности', storybook: background, builder: original });
                    const names = await builder.themeVariableNames();
                    const [left, right] = await Promise.all([
                        readThemeVariables(storybookPage, STORYBOOK_SCOPE, config.root, names),
                        readThemeVariables(builder.frame(), PLUGIN_SCOPE, config.root, names),
                    ]);
                    const diffs = names
                        .filter((name) => left[name] !== undefined && right[name] !== undefined && left[name] !== right[name])
                        .map((name) => ({ theme, name, storybook: left[name] as string, builder: right[name] as string }));
                    themeDiffs.push(...diffs);
                    themePairs = new Set(diffs.map((diff) => themePair(diff.storybook, diff.builder)));
                }
            };

            const shoot = async (left: Locator, right: Locator, withAria = false) =>
                Promise.all([
                    capture(storybookPage, storybookPage, left, STORYBOOK_SCOPE, config.root, prefixes, withAria),
                    capture(builderPage, builder.frame(), right, PLUGIN_SCOPE, config.root, prefixes, withAria),
                ]);

            /** Слой точки: поиск корня во всём документе обеих сторон, снимок в пределах видимой области, сравнение. */
            const compareOverlay = async (): Promise<OverlayResult | undefined> => {
                const overlay = config.overlay;
                if (!overlay) return undefined;
                try {
                    const [left, right] = await Promise.all([
                        markOverlay(storybookPage, overlay.selector),
                        markOverlay(builder.frame(), overlay.selector),
                    ]);
                    const missing = overlayMissing({ storybook: left, builder: right });
                    if (missing) return { status: 'error', error: missing };
                    const [leftVisible, rightVisible] = await Promise.all([
                        visibleArea(storybookPage),
                        visibleArea(builderPage, builder.frameElement),
                    ]);
                    const [leftCapture, rightCapture] = await Promise.all([
                        capture(storybookPage, storybookPage, storybookPage.locator(MARKED_OVERLAY).first(), DOCUMENT_SCOPE, MARKED_OVERLAY, prefixes, false, leftVisible),
                        capture(builderPage, builder.frame(), builder.frameLocator.locator(MARKED_OVERLAY).first(), DOCUMENT_SCOPE, MARKED_OVERLAY, prefixes, false, rightVisible),
                    ]);
                    const comparison = compareCaptures(leftCapture, rightCapture, variableMap, options.pixelThreshold, themePairs);
                    const cropped = { storybook: leftCapture.cropped, builder: rightCapture.cropped };
                    const images = comparison.status !== 'match' ? await saveImages(leftCapture, rightCapture, comparison) : undefined;
                    return overlayResult(strip(comparison), cropped, images);
                } catch (error) {
                    return { status: 'error', error: `Слой: ${error instanceof Error ? error.message : String(error)}` };
                }
            };

            for (const point of matrix.points) {
                try {
                    await render(point);
                    const error = builder.renderError();
                    if (error) {
                        points.push({ point, theme, status: 'error', error });
                        continue;
                    }
                    const left = storybook.root(config.root);
                    const right = builder.root(config.root);
                    if (point.state) {
                        await enterState(storybookPage, left, point.state);
                        await enterState(builderPage, right, point.state);
                    }
                    const [leftCapture, rightCapture] = await shoot(left, right);
                    const overlay = await compareOverlay();
                    if (point.state) {
                        await leaveState(storybookPage, storybookPage, point.state);
                        await leaveState(builderPage, builder.frame(), point.state);
                    }
                    const comparison = compareCaptures(leftCapture, rightCapture, variableMap, options.pixelThreshold, themePairs);
                    points.push({
                        point,
                        theme,
                        status: combineStatus(comparison.status, overlay),
                        comparison: strip(comparison),
                        ...(comparison.status !== 'match' ? { images: await saveImages(leftCapture, rightCapture, comparison) } : {}),
                        ...(overlay ? { overlay } : {}),
                    });
                } catch (error) {
                    points.push({ point, theme, status: 'error', error: error instanceof Error ? error.message : String(error) });
                }
            }

            // Сценарии поведения — один раз, в последней теме, от исходной точки.
            const basePoint = matrix.points.find((point) => point.kind === 'combination' && point.appearance === mapping.defaultAppearance);
            if (theme !== options.themes[options.themes.length - 1] || !basePoint || !config.scenarios.length) continue;
            await render(basePoint);
            for (const step of config.scenarios) {
                try {
                    const left = storybook.root(config.root);
                    const right = builder.root(config.root);
                    await step.run(left, storybookPage as Scope);
                    await step.run(right, builder.frameLocator);
                    await builderPage.waitForTimeout(300);
                    const [leftCapture, rightCapture] = await shoot(left, right, true);
                    const comparison = compareCaptures(leftCapture, rightCapture, variableMap, options.pixelThreshold, themePairs);
                    const ariaDiffers = leftCapture.aria !== rightCapture.aria;
                    const status = ariaDiffers ? 'diff' : comparison.status;
                    scenarios.push({
                        theme,
                        step: step.name,
                        status,
                        aria: { storybook: leftCapture.aria ?? '', builder: rightCapture.aria ?? '' },
                        comparison: strip(comparison),
                        ...(status !== 'match' ? { images: await saveImages(leftCapture, rightCapture, comparison) } : {}),
                    });
                } catch (error) {
                    scenarios.push({ theme, step: step.name, status: 'error', error: error instanceof Error ? error.message : String(error) });
                }
            }
        }
        pairs.push({ storybook: pair.storybook, plugin: pair.plugin, points, scenarios });
    }

    return {
        component,
        status: 'compared',
        durationMs: Date.now() - started,
        findings,
        pairs,
        themeDiffs,
        pluginCoreVersion: info.coreVersion,
        pluginBuild: info.build,
    };
}

