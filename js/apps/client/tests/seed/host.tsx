/** Сквозная проверка использует штатные модели, загрузчики и сборку данных редактора. */
import { http } from '../../src/api/http';
import { authService } from '../../src/api/authService';
import { tokenStore } from '../../src/api/tokenStore';
import { tokenRepository } from '../../src/api/tokenRepository';
import { componentRepository } from '../../src/api/componentRepository';
import type { EditorContextKey } from '../../src/api/editorContracts';
import { Config, buildTheme, resolveStyleReference } from '../../src/controllers';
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
    context: EditorContextKey,
    tokens: { access_token: string; refresh_token: string; expires_in: number },
    preview: { pluginUrl: string },
    matrix: Case[],
) {
    tokenStore.save(tokens);
    authService.getSessionSignal();
    http.defaults.baseURL = '';
    const [snapshot, metadata] = await Promise.all([
        tokenRepository.loadTokenData(context),
        componentRepository.loadComposeComponentData(context),
    ]);
    const theme = buildTheme(snapshot.themeData.meta, snapshot.themeData.variations, true);
    const icons = await getIconCatalog(context.projectId);
    if (!metadata.length) throw new Error('Нет Compose-конфигураций после чтения редактором');
    const plugin = await loadComposePreviewManifest(preview.pluginUrl);
    const frame = document.createElement('iframe');
    frame.width = '600'; frame.height = '400';
    document.body.append(frame);
    if (!frame.contentWindow) throw new Error('Нет окна плагина');
    const session = new ComposePreviewSession(plugin, {
        targetWindow: frame.contentWindow, timeoutMs: 120_000, requestTimeoutMs: 20_000,
    });
    frame.src = plugin.entrypointUrl.href;
    const results: unknown[] = [];
    try {
        await session.waitUntilReady();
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
                const draft = createComponentPreviewDraft({
                    config, theme, args, variationSelections: args,
                    resolveStyleReference: (reference) => resolveStyleReference(metadata, reference),
                    hostDefaults: COMPOSE_HOST_DEFAULTS,
                    themeMode: 'light', themeValuePlatform: 'android',
                    surface: { width: 360, height: 240, background: '#FFFFFFFF' },
                    resolveIconAsset: (name) => iconPreviewAsset(icons, name),
                });
                if (!draft.ok) throw new Error(JSON.stringify({ entry, combination, diagnostics: draft.diagnostics }));
                const assembled = assembleComposePreviewPayload(draft.draft);
                if (!assembled.ok) throw new Error(JSON.stringify({ entry, combination, diagnostics: assembled.diagnostics }));
                let response;
                try {
                    response = await session.send(assembled.payload).result;
                } catch (error) {
                    const detail = {
                        component: entry.component, style: entry.style, combination,
                        error: error instanceof Error ? error.message : String(error),
                        result: error instanceof ComposePreviewResultError ? error.result : undefined,
                    };
                    results.push(detail);
                    throw new Error(JSON.stringify(detail));
                }
                results.push({ component: entry.component, style: entry.style, combination, response });
                // Любой новый код требует явной классификации; допустимых исключений пока нет.
                if (response.type !== 'success' || response.warnings?.length)
                    throw new Error(JSON.stringify(results.at(-1)));
            }
        }
        return results;
    } catch (error) {
        (window as unknown as { seedResults: unknown[] }).seedResults = results;
        throw error;
    } finally {
        session.dispose(); frame.remove();
    }
}
(window as unknown as { checkComposeSeed: typeof run }).checkComposeSeed = run;
