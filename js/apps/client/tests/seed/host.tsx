/** Сквозная проверка использует штатные модели, загрузчики и сборку данных редактора. */
import { http } from '../../src/api/http';
import { authService } from '../../src/api/authService';
import { tokenStore } from '../../src/api/tokenStore';
import { tokenRepository } from '../../src/api/tokenRepository';
import { componentRepository } from '../../src/api/componentRepository';
import type { EditorContextKey } from '../../src/api/editorContracts';
import { assembleWebPreviewPayload, DEFAULT_WEB_STORY_ID } from '../../src/composePreview/webPreview';
import { DesignSystem, Config, buildTheme, resolveStyleReference } from '../../src/controllers';
import { createComponentPreviewDraft } from '../../src/composePreview/draft';
import { assembleComposePreviewPayload } from '../../src/composePreview/assembler';
import { COMPOSE_HOST_DEFAULTS } from '../../src/composePreview/hostDefaults';
import { ComposePreviewSession, ComposePreviewResultError } from '../../src/composePreview/session';
import { loadComposePreviewManifest } from '../../src/composePreview/manifest';
import { getIconCatalog } from '../../src/modules/icons/data/iconCatalogRepository';
import { iconPreviewAsset } from '../../src/modules/icons/domain/iconCatalog';

interface Case {
    component: string;
    style: string;
    combinations: Record<string, string | boolean>[];
}
const canonical = (name: string) => name.toLowerCase().replace(/[^\p{L}\p{N}]/gu, '');

async function run(
    context: EditorContextKey & { seedPlatform?: 'web' | 'compose' },
    tokens: { access_token: string; refresh_token: string; expires_in: number },
    preview: { pluginUrl: string },
    matrix: Case[],
) {
    const events: Record<string, unknown>[] = [];
    const record = (event: string, detail: Record<string, unknown> = {}) =>
        events.push({ atMs: performance.now(), event, ...detail });
    (window as unknown as { seedDiagnostics: unknown }).seedDiagnostics = { events };
    record('start');
    tokenStore.save(tokens);
    authService.getSessionSignal();
    http.defaults.baseURL = '';
    // Полный обход может пережить исходный access token: проверяем настоящий refresh заранее.
    await authService.refreshAccessToken();
    record('session-refreshed');
    const web = context.seedPlatform === 'web';
    const [snapshot, metadata] = await Promise.all([
        tokenRepository.loadTokenData(context),
        web ? componentRepository.loadComponentData(context) : componentRepository.loadComposeComponentData(context),
    ]);
    const theme = buildTheme(snapshot.themeData.meta, snapshot.themeData.variations, true);
    const icons = await getIconCatalog(context.projectId);
    if (!metadata.length) throw new Error('Нет конфигураций после чтения редактором');
    const designSystem = DesignSystem.fromSnapshot({ name: 'seed', componentsData: metadata });
    const plugin = await loadComposePreviewManifest(preview.pluginUrl, web ? 'web' : 'compose');
    const frame = document.createElement('iframe');
    frame.width = '600'; frame.height = '400';
    document.body.append(frame);
    if (!frame.contentWindow) throw new Error('Нет окна плагина');
    const shortText = (value: unknown) => typeof value === 'string' ? value.slice(0, 200) : undefined;
    const observe = (event: MessageEvent) => {
        if (event.source !== frame.contentWindow || event.origin !== plugin.entrypointUrl.origin) return;
        const data = event.data;
        if (!data || typeof data !== 'object' || typeof data.type !== 'string') return;
        record('message', {
            type: shortText(data.type), requestId: shortText(data.requestId ?? data.result?.requestId),
            resultType: shortText(data.result?.type), code: shortText(data.result?.code),
        });
    };
    window.addEventListener('message', observe);
    const session = new ComposePreviewSession(plugin, {
        targetWindow: frame.contentWindow, timeoutMs: 120_000, requestTimeoutMs: 20_000,
    });
    frame.src = plugin.entrypointUrl.href;
    const results: unknown[] = [];
    let failed = false;
    try {
        await session.waitUntilReady();
        record('ready');
        for (const entry of matrix) {
            const meta = metadata.find((m) => canonical(m.name) === canonical(entry.component));
            if (!meta) throw new Error(`Нет компонента ${entry.component}`);
            const appearance = meta.sources.configs.find((c) => c.name === entry.style);
            if (!appearance) throw new Error(`Нет оформления ${entry.component}/${entry.style}`);
            const config = new Config(meta, appearance.id);
            for (const combination of entry.combinations) {
                const args: Record<string, string> = {};
                for (const variation of config.getVariations()) {
                    const value = combination[variation.getName()];
                    if (value === false || value === undefined) continue;
                    const style = variation.getStyles()?.find((s) => s.getName() === String(value));
                    if (!style) throw new Error(`Нет стиля ${entry.style}/${variation.getName()}/${value}`);
                    args[variation.getName()] = style.getID();
                }
                const assembleCompose = () => {
                    const draft = createComponentPreviewDraft({
                        config, theme, args, variationSelections: args,
                        resolveStyleReference: (reference) => resolveStyleReference(metadata, reference),
                        hostDefaults: COMPOSE_HOST_DEFAULTS,
                        themeMode: 'light', themeValuePlatform: 'android',
                        surface: { width: 360, height: 240, background: '#FFFFFFFF' },
                        resolveIconAsset: (name) => iconPreviewAsset(icons, name),
                    });
                    if (!draft.ok) throw new Error(JSON.stringify({ entry, combination, diagnostics: draft.diagnostics }));
                    return assembleComposePreviewPayload(draft.draft);
                };
                const assembled = web
                    ? assembleWebPreviewPayload({
                          config, theme, args, themeMode: 'light', storyId: DEFAULT_WEB_STORY_ID,
                          storyProps: {}, backgroundToken: 'light.background.default.primary', designSystem,
                          describedRelated: (await session.describeComponent(entry.component).result).relatedComponents,
                      })
                    : assembleCompose();
                if (!assembled.ok) throw new Error(JSON.stringify({ entry, combination, diagnostics: assembled.diagnostics }));
                let response;
                const started = performance.now();
                try {
                    const request = session.send(assembled.payload);
                    record('send', { requestId: request.requestId, component: entry.component, style: entry.style, combination });
                    response = await request.result;
                } catch (error) {
                    const detail = {
                        component: entry.component, style: entry.style, combination,
                        elapsedMs: performance.now() - started,
                        error: error instanceof Error ? error.message : String(error),
                        result: error instanceof ComposePreviewResultError ? error.result : undefined,
                    };
                    results.push(detail);
                    throw new Error(JSON.stringify(detail));
                }
                results.push({ component: entry.component, style: entry.style, combination, elapsedMs: performance.now() - started, response });
                // Любой новый код требует явной классификации; допустимых исключений пока нет.
                if (response.type !== 'success' || response.warnings?.length)
                    throw new Error(JSON.stringify(results.at(-1)));
            }
        }
        return results;
    } catch (error) {
        failed = true;
        record('failure');
        (window as unknown as { seedResults: unknown[] }).seedResults = results;
        throw error;
    } finally {
        window.removeEventListener('message', observe);
        session.dispose();
        // Сохраняем iframe до снимка Playwright: иначе диагностика показывает пустую страницу.
        if (!failed) frame.remove();
    }
}
(window as unknown as { checkComposeSeed: typeof run }).checkComposeSeed = run;
