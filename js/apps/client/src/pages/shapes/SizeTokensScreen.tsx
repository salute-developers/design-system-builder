import { useCallback, useEffect, useReducer, useRef, useState, type CSSProperties } from 'react';
import type { DraftRefreshChange, DraftRefreshOptions, EditorContextKey, TenantTokenValueDto } from '../../api/editorContracts';
import type { DimensionToken, NativePlatform } from '../../modules/sizeTokens/domain/types';
import { OtherThemesSection, cssPx, webValue } from '../../components/tokenWorkspace/OtherThemesSection';
import { useNavigate } from 'react-router-dom';
import { useTokenReset } from '../../features/versionJournal/tokenReset';
import { TokenResetJournalLink } from '../../features/versionJournal/TokenResetJournalLink';
import { saveTokenEnabled } from '../../api/tokenEnabled';

import '../../styles/size-tokens.css';

import type { DesignSystem, Theme } from '../../controllers';
import { useAddressedToken } from '../../hooks/useAddressedToken';
import {
    groupRampName,
    resolvePaletteStep,
    resolveTokenGroupId,
    type PaletteRampRef,
    type ThemePalette,
} from '../../modules/palette';
import {
    buildSections,
    compareTokens,
    defaultToken,
    deletedTogether,
    deletionUsage,
    layerColorLabel,
    layerOpacity,
    layerWithColor,
    newTokenFromName,
    newTokenName,
    normalizeNewName,
    reloadSizeTokensChecked,
    saveSizeTokenDescription,
    scopeLayers,
    SizeTokenOperationError,
    SIZE_MESSAGES,
    THEME_TOKEN_TYPE,
    withLayer,
    withAllPlatformLayers,
    type DeletedUsage,
    type LayerScope,
    type ShadowLayer,
    type SizeToken,
    type SizeTokenContext,
    type SizeTokenKind,
} from '../../modules/sizeTokens';
import { ColorPickerPopover } from '../colors/ui/ColorPickerPopover';
import { useSizeTokenEditor } from './useSizeTokenEditor';
import { SizeTokenBoard } from './ui/SizeTokenBoard';
import { DeleteSizeTokenDialog } from './ui/SizeTokenDialogs';
import { SizeTokenInspector } from './ui/SizeTokenInspector';
import { SizeTokensPlaceholder, SIZES_PANELS_KEY } from './ui/SizeTokensPlaceholder';
import { SizeTokenTree, type CreatingRow } from './ui/SizeTokenTree';
import {
    TokenPlatformMenu,
    useHideDisabled,
    usePanelWidths,
    useTokenPlatforms,
    type TokenPlatform,
} from '../../components/tokenWorkspace';
import { useReportEditorFocus } from '../../features/aiChat/EditorFocusContext';

export interface SizeTokensScreenProps {
    context: SizeTokenContext;
    designSystem: DesignSystem;
    theme: Theme;
    /** Палитра темы: ступени для цвета слоя тени. */
    palette: ThemePalette | null;
    rerender: () => void;
    /** Имена токенов с неопубликованными изменениями темы. */
    changedTokenNames?: Set<string>;
    /** Перечитать тему редактора: после сброса описание токена приходит из модели темы. */
    reload?: () => void;
    /** Подтверждённое обновление снимка темы и метаданных после отмены. */
    refreshChanges?: (changes: DraftRefreshChange[], options?: DraftRefreshOptions) => Promise<void>;
}

const COLLAPSED_KEY = 'ds_size_tokens_collapsed';

const readCollapsed = (): Partial<Record<SizeTokenKind, boolean>> => {
    try {
        const raw = localStorage.getItem(COLLAPSED_KEY);
        return raw ? JSON.parse(raw) : {};
    } catch {
        return {};
    }
};

const writeCollapsed = (value: Partial<Record<SizeTokenKind, boolean>>) => {
    try {
        localStorage.setItem(COLLAPSED_KEY, JSON.stringify(value));
    } catch {
        // Хранилище браузера недоступно: состояние разделов просто не запомнится.
    }
};

/** Значение размера для сравнения тем: px веба или «Full» у полного скругления. */
const sizeLabel = (px: number | null) => (px === null ? 'Full' : `${px} px`);

/** Блок «В других темах» размера: значение веба в px. */
const SizeOtherThemes = ({ context, token }: { context: EditorContextKey; token: DimensionToken }) => {
    const describe = useCallback(
        (values: TenantTokenValueDto[]) => {
            const raw = webValue(values, token.tokenId, null);
            const label = sizeLabel(cssPx(Array.isArray(raw) ? raw[0] : raw));
            return [label];
        },
        [token.tokenId],
    );
    return (
        <OtherThemesSection
            context={context}
            tokenIds={[token.tokenId]}
            addressTokenId={token.tokenId}
            columns={['Значение']}
            describe={describe}
        />
    );
};

/** Токен с числами платформы предпросмотра для борда: своё или текущее значение iOS и Android, иначе Web. */
const sizeTokenForPlatform = (token: SizeToken, platform: TokenPlatform): SizeToken => {
    // У Web нет своих и построенных значений платформы: остаётся значение Web.
    const key = platform as NativePlatform;
    if (token.kind === 'shadow')
        return { ...token, layers: (token.platforms[key] ?? token.native[key] ?? token).layers };
    const native = token.fullRounding ? null : (token.platforms[key] ?? token.native[key]);
    return { ...token, valuePx: native ?? token.valuePx };
};

/** Выбранный токен темы: экран размонтируется на время перезагрузки темы и должен вернуть выбор. */
const lastSelection = new Map<string, string | null>();

const errorText = (error: unknown) => (error instanceof Error ? error.message : String(error));

interface Deleting {
    token: SizeToken;
    title: string;
    names: string[];
    components: DeletedUsage[];
    busy: boolean;
    error: string | null;
}

/** Раздел «Отступы, радиусы и тени» по секции Figma `07 · Sizes & Radius · Handoff`. */
export const SizeTokensScreen = (props: SizeTokensScreenProps) => {
    const { context, designSystem, theme, palette } = props;
    const navigate = useNavigate();
    const { session, editor, status } = useSizeTokenEditor(props);
    const parameters = designSystem.getParameters();
    const data = session.data;
    const published = Boolean(context.versionId);
    const readOnly = published || parameters?.readOnly === true || data?.canEdit === false;
    const canDelete = !readOnly && ['maintainer', 'owner'].includes(parameters?.effectiveRole ?? '');

    const [query, setQuery] = useState('');
    const [searchOpen, setSearchOpen] = useState(false);
    const [collapsed, setCollapsed] = useState(readCollapsed);
    const selectionKey = `${context.projectId}:${context.designSystemId}:${context.tenantId}:${context.versionId ?? ''}`;
    const [selectedId, setSelectedId] = useState<string | null>(() => lastSelection.get(selectionKey) ?? null);
    useEffect(() => void lastSelection.set(selectionKey, selectedId), [selectionKey, selectedId]);
    useEffect(() => writeCollapsed(collapsed), [collapsed]);
    const [creating, setCreating] = useState<CreatingRow | null>(null);
    const [deleting, setDeleting] = useState<Deleting | null>(null);
    const [removing, setRemoving] = useState(false);
    const tokenReset = useTokenReset(context, async (changes, options) => {
        if (props.refreshChanges) await props.refreshChanges(changes, options);
        else await props.reload?.();
        await reloadSizeTokensChecked(session);
        props.rerender();
    });
    const [notice, setNotice] = useState<string | null>(null);
    const [picker, setPicker] = useState<{ tokenId: string; scope: LayerScope; index: number } | null>(null);
    const { panels, separator } = usePanelWidths(SIZES_PANELS_KEY);
    // Описание живёт в модели темы: после его правки экран перерисовывается сам, не дожидаясь оболочки.
    const [, redraw] = useReducer((value: number) => value + 1, 0);

    const savedTokens = data?.tokens ?? [];
    const tokens = editor.tokens();
    const shown = editor.shownTokens();
    /** Признак `enabled` определения токена: из модели темы, как описание. */
    const tokenEnabled = (token: SizeToken) =>
        props.theme.getToken?.(token.name, THEME_TOKEN_TYPE[token.kind])?.getEnabled?.() ?? true;
    const [hideDisabled, setHideDisabled] = useHideDisabled();
    const {
        previewPlatform: platform,
        editPlatform: platformScope,
        setPreviewPlatform,
        setEditPlatform,
    } = useTokenPlatforms();
    const inspectorPlatform = platformScope === 'all' ? 'web' : platformScope;
    useEffect(() => setPicker(null), [platformScope]);
    // Дерево показывает числа платформы предпросмотра, как борд.
    const sections = buildSections(
        (hideDisabled ? shown.filter(tokenEnabled) : shown).map((token) => sizeTokenForPlatform(token, platform)),
        query,
    );

    // Адрес из журнала: `?tokenId` выбирает токен раздела; токена нет на выбранной границе — источник недоступен.
    const addressed = useAddressedToken(context, (name) =>
        data ? savedTokens.some((token) => token.name === name) : true,
    );
    const appliedAddress = useRef<string | null>(null);
    const [picked, setPicked] = useState(false);
    const [scrollTo, setScrollTo] = useState<string | null>(null);
    useEffect(() => {
        if (!data || !addressed.requestedTokenName || appliedAddress.current === addressed.tokenId) return;
        const target = savedTokens.find((token) => token.name === addressed.requestedTokenName);
        if (!target) return;
        appliedAddress.current = addressed.tokenId ?? null;
        setSelectedId(target.tokenId);
        setCollapsed((current) => ({ ...current, [target.kind]: false }));
        setScrollTo(target.tokenId);
    }, [addressed.requestedTokenName, addressed.tokenId, data]);
    // Выбранная строка дерева видна: после выбора по адресу или на борде дерево прокручивается к ней.
    useEffect(() => {
        if (!scrollTo) return;
        document.querySelector(`[data-token-id="${CSS.escape(scrollTo)}"]`)?.scrollIntoView?.({ block: 'nearest' });
        setScrollTo(null);
    }, [scrollTo]);

    /** Пока источник адреса недоступен и пользователь ничего не выбрал, другой токен источником не выбирается. */
    const unavailable = addressed.unavailable && !picked;
    const saved = unavailable
        ? null
        : (savedTokens.find((token) => token.tokenId === selectedId) ?? defaultToken(savedTokens));
    const selected = saved ? (tokens.find((token) => token.tokenId === saved.tokenId) ?? saved) : null;
    useReportEditorFocus(selected ? { token: { id: selected.tokenId, name: selected.name } } : undefined);
    const boardKind = selected?.kind ?? 'radius';
    // Борд показывает значения платформы предпросмотра: свои или построенные из Web числа iOS и Android.
    const board = (buildSections(shown).find((section) => section.kind === boardKind)?.tokens ?? []).map((token) =>
        sizeTokenForPlatform(token, platform),
    );

    const select = (token: SizeToken) => {
        setSelectedId(token.tokenId);
        setPicked(true);
        setScrollTo(token.tokenId);
        // Выбор сохраняет адрес в маршруте: переключатель тем открывает тот же токен в другой теме.
        appliedAddress.current = null;
        addressed.selectTokenName(token.name);
    };

    /** «+» у раздела открывает строку нового токена внизу раздела, как в «Цветах»; раздел разворачивается. */
    const startCreating = (kind: SizeTokenKind) => {
        setCollapsed((current) => ({ ...current, [kind]: false }));
        setCreating({ kind, busy: false, error: null });
    };

    /** Имя из строки дерева создаёт токен со значением по умолчанию раздела; значение правится в инспекторе. */
    const create = async (kind: SizeTokenKind, name: string) => {
        if (!creating || creating.busy) return;
        const result = newTokenFromName(kind, name, savedTokens);
        if ('error' in result) return setCreating({ kind, busy: false, error: result.error });
        setCreating({ kind, busy: true, error: null });
        try {
            const created = await editor.create(result.request);
            const first = [...created].sort(compareTokens)[0];
            if (first) {
                setSelectedId(first.tokenId);
                setPicked(true);
                // Новый токен попадает в адрес, как при выборе: переключатель тем откроет его же.
                appliedAddress.current = null;
                addressed.selectTokenName(first.name);
            }
            setCreating(null);
        } catch (error) {
            const message =
                error instanceof SizeTokenOperationError && error.code === 'TOKEN_NAME_CONFLICT'
                    ? SIZE_MESSAGES.exists(newTokenName(kind, normalizeNewName(kind, name)))
                    : errorText(error);
            setCreating({ kind, busy: false, error: message });
        }
    };

    /** Удаление после подтверждения: ошибка остаётся в окне. */
    const remove = async (token: SizeToken) => {
        if (removing) return;
        setRemoving(true);
        setDeleting((current) => current && { ...current, busy: true, error: null });
        try {
            await editor.remove(token);
            setDeleting(null);
            // Удаление из дерева другого токена не меняет выбор.
            if (deletedTogether(savedTokens, token).some((item) => item.tokenId === selected?.tokenId))
                setSelectedId(null);
            setNotice(null);
        } catch (error) {
            setDeleting((current) => current && { ...current, busy: false, error: errorText(error) });
        } finally {
            setRemoving(false);
        }
    };

    /** Удаление всегда подтверждается: случайный щелчок по корзине не удаляет токен. */
    const requestDelete = (token: SizeToken) => {
        const components = deletionUsage(savedTokens, token);
        setDeleting({
            token,
            title: token.name,
            names: deletedTogether(savedTokens, token).map((item) => item.name),
            components,
            busy: false,
            error: null,
        });
    };

    const openComponent = (name: string) =>
        navigate(
            `../components/${encodeURIComponent(name)}${context.versionId ? `?versionId=${encodeURIComponent(context.versionId)}` : ''}`,
        );

    /** Описание токена хранит определение токена; модель темы держит его после загрузки темы. */
    const themeToken = (token: SizeToken) => props.theme.getToken?.(token.name, THEME_TOKEN_TYPE[token.kind]);
    const liveTheme = useRef(props.theme);
    liveTheme.current = props.theme;
    const describe = async (token: SizeToken, description: string) => {
        await saveSizeTokenDescription(context, token.tokenId, description);
        themeToken(token)?.setDescription?.(description || undefined);
        redraw();
        props.rerender();
    };

    const setEnabled = async (token: SizeToken, enabled: boolean) => {
        await saveTokenEnabled(context, [token.tokenId], enabled, ['shape', 'spacing', 'shadow']);
        // Тема могла пересоздаться, пока шёл запрос: признак пишется в текущую, а не в тему момента щелчка.
        liveTheme.current.getToken?.(token.name, THEME_TOKEN_TYPE[token.kind])?.setEnabled?.(enabled);
        redraw();
        props.rerender();
    };

    /** Имя растяжки палитры в группе, к которой палитра относит токен тени, как во вкладке «Библиотека». */
    const rampName = (tokenName: string) => (reference: PaletteRampRef) =>
        palette ? groupRampName(palette, resolveTokenGroupId(palette, tokenName), reference) : undefined;

    if (!data)
        return <SizeTokensPlaceholder failed={Boolean(session.loadError)} onRetry={() => void editor.reload()} />;

    const save = selected ? editor.status(selected.tokenId) : { state: 'saved' as const, error: null };
    const openPicker = picker && selected?.tokenId === picker.tokenId && !readOnly ? picker : null;
    const pickerLayer: ShadowLayer | null =
        openPicker && selected
            ? (scopeLayers(selected, openPicker.scope)?.[openPicker.index] ??
              (platformScope === 'all' && selected.kind === 'shadow'
                  ? (selected.platforms.ios?.layers[openPicker.index] ??
                    selected.native.ios?.layers[openPicker.index] ??
                    selected.platforms.android?.layers[openPicker.index] ??
                    selected.native.android?.layers[openPicker.index])
                  : null) ??
              null)
            : null;
    /** Ошибка операции другого токена, создания или удаления, которая повторяется автоматически. */
    const otherError = status.state === 'error' && save.state !== 'error' ? status.error : null;

    return (
        <div className="size-tokens-screen st-shell" data-testid="size-tokens-screen" data-editor-section="shapes">
            <section
                className="st-workbench"
                style={{ '--panel-left': `${panels.left}px`, '--panel-right': `${panels.right}px` } as CSSProperties}
            >
                <button type="button" className="panel-resizer panel-resizer-left" {...separator('left')} />
                <button type="button" className="panel-resizer panel-resizer-right" {...separator('right')} />
                <SizeTokenTree
                    sections={sections}
                    selectedId={selected?.tokenId ?? null}
                    changedNames={props.changedTokenNames}
                    query={query}
                    searchOpen={searchOpen}
                    collapsed={collapsed}
                    editable={!readOnly}
                    canDelete={canDelete}
                    onSelect={select}
                    onDelete={requestDelete}
                    onQuery={setQuery}
                    onSearchOpen={setSearchOpen}
                    onToggle={(kind) => setCollapsed((current) => ({ ...current, [kind]: !current[kind] }))}
                    onAdd={startCreating}
                    creating={creating}
                    onCreate={(kind, name) => void create(kind, name)}
                    onCancelCreate={() => setCreating(null)}
                    onRename={readOnly ? undefined : (token, name) => editor.rename(token, name)}
                    isDisabled={(token) => !tokenEnabled(token)}
                    hideDisabled={hideDisabled}
                    onHideDisabled={() => setHideDisabled(!hideDisabled)}
                />
                <main className="preview-canvas">
                    {tokenReset.groupActionId && (
                        <div className="st-banner" role="alert">
                            <TokenResetJournalLink context={context} />
                        </div>
                    )}
                    <header className="st-preview-header">
                        <strong>Предпросмотр</strong>
                        <TokenPlatformMenu platform={platform} onSelect={setPreviewPlatform} />
                    </header>
                    <SizeTokenBoard
                        kind={boardKind}
                        tokens={board}
                        selectedId={selected?.tokenId ?? null}
                        themeName={theme.getName()}
                        onSelect={select}
                    />
                </main>
                <aside className="properties-panel">
                    {tokenReset.error && (
                        <div className="st-banner" role="alert">
                            {tokenReset.error}
                            {tokenReset.refreshFailed && (
                                <button type="button" disabled={tokenReset.busy} onClick={() => void tokenReset.retryRefresh()}>
                                    Повторить загрузку данных
                                </button>
                            )}
                        </div>
                    )}
                    {notice && (
                        <div className="st-banner" role="status">
                            {notice}
                        </div>
                    )}
                    {unavailable && (
                        <div className="st-banner" role="status" data-testid="size-tokens-unavailable">
                            Точный источник токена недоступен.
                        </div>
                    )}
                    {selected && saved && (
                        <SizeTokenInspector
                            otherThemes={
                                saved.kind !== 'shadow' ? (
                                    <SizeOtherThemes context={context} token={saved} />
                                ) : undefined
                            }
                            key={selected.tokenId}
                            platform={inspectorPlatform}
                            allPlatforms={platformScope === 'all'}
                            editingPlatform={platformScope}
                            onSelectPlatform={setEditPlatform}
                            token={selected}
                            saved={saved}
                            editable={!readOnly}
                            published={published}
                            canDelete={canDelete}
                            description={themeToken(selected)?.getDescription?.() ?? ''}
                            onDescribe={readOnly ? undefined : (value) => describe(selected, value)}
                            enabled={tokenEnabled(selected)}
                            onToggleEnabled={(enabled) => setEnabled(selected, enabled)}
                            onRename={readOnly ? undefined : (value) => editor.rename(selected, value)}
                            onReset={readOnly ? undefined : () => void tokenReset.reset(new Set([selected.tokenId]))}
                            resetDisabled={tokenReset.busy || tokenReset.refreshFailed || !props.changedTokenNames?.has(selected.name)}
                            save={save}
                            otherError={otherError}
                            colorLabel={(layer) => layerColorLabel(layer, rampName(selected.name))}
                            picker={openPicker}
                            onOpenPicker={(scope, index) =>
                                setPicker((current) =>
                                    current?.tokenId === selected.tokenId &&
                                    current.scope === scope &&
                                    current.index === index
                                        ? null
                                        : { tokenId: selected.tokenId, scope, index },
                                )
                            }
                            onChange={(change) => editor.update(selected.tokenId, change, platformScope)}
                            onDelete={() => requestDelete(selected)}
                            onRetry={() => editor.retry(otherError ? undefined : selected.tokenId)}
                            onOpenComponent={openComponent}
                        />
                    )}
                </aside>
                {selected && openPicker && pickerLayer && (
                    <ColorPickerPopover
                        // Состояние выбора цвета принадлежит слою: другой слой открывает новый выбор.
                        key={`${selected.tokenId}:${openPicker.scope}:${openPicker.index}`}
                        label={`${selected.name}, слой ${openPicker.index + 1}`}
                        // Цвет слоя тени — только сплошной цвет: без `paint` выбор цвета не предлагает градиент.
                        value={{
                            value: pickerLayer.colorRef ?? pickerLayer.color,
                            raw: pickerLayer.colorRef ?? pickerLayer.color,
                            resolved: pickerLayer.color,
                            baseColor: pickerLayer.color,
                            paletteLabel: layerColorLabel(pickerLayer, rampName(selected.name)),
                            opacity: layerOpacity(pickerLayer) / 100,
                            kind: 'color',
                            paint: null,
                            missing: null,
                            platforms: {},
                        }}
                        platform={openPicker.scope}
                        palette={palette}
                        tokenName={selected.name}
                        resolveColor={(color) =>
                            (palette ? resolvePaletteStep(palette, color, selected.name)?.hex : null) ??
                            (color.startsWith('#') ? color : null)
                        }
                        // Ступень из вкладки «Библиотека» отправляется ссылкой `[type.shade.step][opacity]`, цвет «Вручную» — HEX.
                        onCommit={(paint) => {
                            if (paint.kind !== 'color') return;
                            const change = (layer: ShadowLayer) =>
                                layerWithColor(
                                    layer,
                                    paint.color,
                                    palette ? resolvePaletteStep(palette, paint.color, selected.name)?.hex : null,
                                );
                            editor.update(
                                selected.tokenId,
                                (current) => {
                                    if (platformScope === 'all' && selected.kind === 'shadow') {
                                        return withAllPlatformLayers(current, selected, (layers) => {
                                            const next = [...layers];
                                            while (next.length <= openPicker.index) next.push({ ...pickerLayer });
                                            next[openPicker.index] = change(next[openPicker.index]);
                                            return next;
                                        });
                                    }
                                    const value =
                                        current.kind === 'shadow' &&
                                        openPicker.scope !== 'web' &&
                                        !current.platforms[openPicker.scope] &&
                                        selected.kind === 'shadow'
                                            ? {
                                                  ...current,
                                                  platforms: {
                                                      ...current.platforms,
                                                      [openPicker.scope]:
                                                          selected.native[openPicker.scope]?.layers ?? current.layers,
                                                  },
                                              }
                                            : current;
                                    return withLayer(value, openPicker.scope, openPicker.index, change);
                                },
                                platformScope,
                            );
                        }}
                        onClose={() => setPicker(null)}
                    />
                )}
            </section>
            {deleting && (
                <DeleteSizeTokenDialog
                    title={deleting.title}
                    names={deleting.names}
                    components={deleting.components}
                    busy={deleting.busy}
                    error={deleting.error}
                    onCancel={() => setDeleting(null)}
                    onConfirm={() => void remove(deleting.token)}
                />
            )}
        </div>
    );
};
