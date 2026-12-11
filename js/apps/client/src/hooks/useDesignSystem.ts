import { getDsReadBoundary } from '../api/dsReadBoundary';
import type { DraftRefreshOptions } from '../api/editorContracts';
import { useCallback, useEffect, useRef, useState } from 'react';
import { isAxiosError } from 'axios';
import { observeTokenValueRevisions, observeSubjectAddresses } from '../api/subjectRevisions';

import { DesignSystem, Config, Theme } from '../controllers';
import { applyDraftChanges, pendingDraftTokens, setActiveDraftContext } from '../utils';
import { loadThemeEditor, loadThemeShell } from '../api/themeEditorRepository';
import { EditorSectionData } from '../features/themeEditor/EditorSectionData';
import { sectionTokenTypes, type EditorSection } from '../features/themeEditor/editorSections';
import { notifyEditorDataInvalidated, subscribeEditorDataRefresh } from '../api/draftInvalidationStream';
import { invalidateEditorReads } from '../api/editorReads';
import type {
    EditorContextKey,
    ThemeEditorSnapshot,
    DraftRefreshChange,
    TokenDefinitionDto,
} from '../api/editorContracts';
import type { AutosaveStatus } from '../api/tokenAutosaveQueue';
import { ThemeEditorSession, type ComponentsScope } from '../features/themeEditor/ThemeEditorSession';
import { preservePendingComponents } from '../features/themeEditor/preservePendingComponents';
import { keepLoadedComponents, keepUnchangedComponents } from '../features/themeEditor/keepLoadedComponents';
import type { ThemePalette } from '../modules/palette';
import { getActivePalette, setActivePalette } from '../palette/activePalette';
import { paletteRepository, setPaletteSession } from '../palette/paletteSession';
import {
    getDraftAutosaveStatus,
    getDraftSaveTokenTypes,
    getDraftSaveTokenValues,
    recordDraftSave,
    retryDraftAutosave,
    subscribeDraftAutosaveStatus,
    getDraftSaveColorStructure,
} from '../api/draftAutosaveActivity';

const loadErrorFor = (error: unknown): 'forbidden' | 'not-found' | 'failed' => {
    if (isAxiosError(error)) {
        return ({ 403: 'forbidden', 404: 'not-found' } as const)[error.response?.status ?? 0] ?? 'failed';
    }
    return [error instanceof Error, (error as Error)?.message === 'TENANT_DESIGN_SYSTEM_MISMATCH'].every(Boolean)
        ? 'not-found'
        : 'failed';
};

/**
 * Состояние загрузки выбранной зоны редактора. В разделе компонентов смена компонента внутри уже загруженного
 * раздела отдаётся отдельно (`componentLoading`/`componentError`): страница раздела остаётся смонтированной,
 * загрузка видна только в настройке и превью. Остальные разделы ведут себя как раньше.
 */
export const sectionStatus = ({
    selected,
    componentSection,
    sectionReady,
    error,
    areaLoaded,
}: {
    selected: boolean;
    componentSection: boolean;
    sectionReady: boolean;
    error?: string;
    areaLoaded: boolean;
}) => {
    const componentSwitch = componentSection && areaLoaded;
    return {
        sectionLoading: selected && !sectionReady && !componentSwitch,
        sectionError: componentSwitch ? undefined : error,
        componentLoading: selected && !sectionReady && componentSwitch,
        componentError: componentSwitch ? error : undefined,
    };
};

export const useDesignSystem = (
    designSystemProjectId?: EditorContextKey,
    includeExtraTokens = true,
    selection?: { section: EditorSection; component?: string },
) => {
    const [designSystem, setDesignSystem] = useState<DesignSystem | null>(null);
    const [theme, setTheme] = useState<Theme | null>(null);
    const [components, setComponents] = useState<Config[] | null>(null);
    const [composeComponents, setComposeComponents] = useState<Config[]>([]);
    const [hasComposeComponents, setHasComposeComponents] = useState(false);
    const [hasConfiguredComponents, setHasConfiguredComponents] = useState(false);
    const [tokenDefinitions, setTokenDefinitions] = useState<TokenDefinitionDto[]>([]);
    const [colorTokenGroups, setColorTokenGroups] = useState<ThemeEditorSnapshot['colorTokenGroups']>();
    const [palette, setPaletteState] = useState<ThemePalette | null>(null);
    const [paletteError, setPaletteError] = useState<Error | null>(null);
    const tenantRef = useRef<string>();
    const [incompleteTokenIds, setIncompleteTokenIds] = useState<string[]>([]);
    const [loadError, setLoadError] = useState<'forbidden' | 'not-found' | 'failed' | null>(null);
    const [reloadTrigger, setReloadTrigger] = useState<object>({});
    const [autosaveStatus, setAutosaveStatus] = useState<AutosaveStatus>('saved');
    const [autosaveErrorMessage, setAutosaveErrorMessage] = useState<string>();
    const autosaveContextKey = designSystemProjectId
        ? [designSystemProjectId.projectId, designSystemProjectId.designSystemId, designSystemProjectId.tenantId].join(
              ':',
          )
        : '';
    const [lastSave, setLastSave] = useState<{ key: string; time: number }>();
    const [refreshRevision, setRefreshRevision] = useState(0);
    const autosaveSession = useRef<ThemeEditorSession | null>(null);
    const sectionData = useRef<EditorSectionData>();
    const sectionLoader = useRef<() => Promise<void>>();
    const selectionRef = useRef(selection);
    selectionRef.current = selection;
    const sectionKey = JSON.stringify([
        autosaveContextKey,
        typeof designSystemProjectId === 'object' ? designSystemProjectId.versionId : undefined,
        selection,
    ]);
    const currentSectionKey = useRef(sectionKey);
    currentSectionKey.current = sectionKey;
    // Тот же ключ без выбранного компонента: смена компонента внутри загруженного раздела не считается загрузкой
    // раздела и не должна размонтировать страницу (меню, шапку, хост Compose-плагина).
    const sectionAreaKey = JSON.stringify([
        autosaveContextKey,
        typeof designSystemProjectId === 'object' ? designSystemProjectId.versionId : undefined,
        selection?.section,
    ]);
    const currentSectionAreaKey = useRef(sectionAreaKey);
    currentSectionAreaKey.current = sectionAreaKey;
    const [sectionState, setSectionState] = useState<{ key: string; error?: string }>();
    const [loadedSectionArea, setLoadedSectionArea] = useState<string>();

    useEffect(() => {
        void sectionLoader.current?.();
    }, [sectionKey]);

    // Просьба перечитать черновик (например, после хода ИИ-ассистента с записью) приходит без события потока: курсор
    // черновика не меняется, поэтому счётчик журнала перечитывается по отдельной ревизии, как после локальной отмены.
    const refreshContext = typeof designSystemProjectId === 'object' ? designSystemProjectId : undefined;
    const refreshContextKey = refreshContext
        ? `${refreshContext.projectId}:${refreshContext.designSystemId}:${refreshContext.versionId ?? ''}`
        : '';
    useEffect(() => {
        if (!refreshContext) return;
        // Подписка зависит только от ключа контекста: объект контекста пересоздаётся при каждом рендере.
        return subscribeEditorDataRefresh(refreshContext, () => setRefreshRevision((revision) => revision + 1));
    }, [refreshContextKey]);

    useEffect(() => {
        const revalidate = () => {
            if (selectionRef.current?.section === 'components') void sectionLoader.current?.();
        };
        window.addEventListener('focus', revalidate);
        return () => window.removeEventListener('focus', revalidate);
    }, []);

    useEffect(() => {
        if (typeof designSystemProjectId !== 'object' || designSystemProjectId.versionId) return;
        let observedSave: number | undefined;
        return subscribeDraftAutosaveStatus(designSystemProjectId, (status, time, errorMessage) => {
            setAutosaveStatus(status);
            setAutosaveErrorMessage(errorMessage);
            if (time !== undefined) {
                setLastSave({ key: autosaveContextKey, time });
                if (time !== observedSave) {
                    const types = getDraftSaveTokenTypes(designSystemProjectId);
                    const values = getDraftSaveTokenValues(designSystemProjectId);
                    const structure = getDraftSaveColorStructure(designSystemProjectId);
                    const applied = structure
                        ? sectionData.current?.acceptColorStructure(structure, values)
                        : values && sectionData.current?.acceptConfirmedValues(values);
                    if (!applied) {
                        if (types) sectionData.current?.invalidateTokenTypes(types);
                        else sectionData.current?.invalidate(new Set(['theme-tokens']));
                    }
                }
                observedSave = time;
            }
            if (status === 'saved') void sectionLoader.current?.();
        });
    }, [designSystemProjectId, autosaveContextKey]);

    useEffect(() => {
        const controller = new AbortController();
        sectionData.current = undefined;
        sectionLoader.current = undefined;
        const loadDesignSystems = async () => {
            setLoadError(null);
            setActivePalette(null);
            setPaletteSession(null);
            setPaletteState(null);
            setColorTokenGroups(undefined);
            setPaletteError(null);
            tenantRef.current = typeof designSystemProjectId === 'object' ? designSystemProjectId.tenantId : undefined;
            if (typeof designSystemProjectId === 'object') {
                let historicalMode = Boolean(designSystemProjectId.versionId);
                setActiveDraftContext(null);
                setDesignSystem(null);
                setHasConfiguredComponents(false);
                setTheme(null);
                setComponents(null);
                setComposeComponents([]);
                let localPaletteRead = 0;
                const applySnapshot = (
                    snapshot: ThemeEditorSnapshot,
                    tokensChanged: boolean,
                    componentsChanged: boolean,
                    componentsScope: ComponentsScope = 'full',
                ) => {
                    const nextPalette =
                        paletteRepository.source === 'local' ? getActivePalette() : (snapshot.palette ?? null);
                    const nextDesignSystem = DesignSystem.fromSnapshot({
                        name: snapshot.designSystem.name,
                        version: snapshot.publicationVersion,
                        parameters: snapshot.parameters,
                        themeData: snapshot.themeData,
                        componentsData: snapshot.componentsData,
                        composeComponentsData: snapshot.composeComponentsData,
                    });
                    setDesignSystem(nextDesignSystem);
                    setHasComposeComponents(
                        snapshot.hasComposeComponents ?? Boolean(snapshot.composeComponentsData?.length),
                    );
                    setHasConfiguredComponents(
                        snapshot.hasComponents ??
                            Boolean(snapshot.componentsData.length || snapshot.composeComponentsData?.length),
                    );
                    if (tokensChanged) {
                        setIncompleteTokenIds(snapshot.incompleteTokenIds);
                        const definitions = Object.values(snapshot.tokenDefinitionsByName ?? {});
                        setTokenDefinitions(definitions);
                        setColorTokenGroups(snapshot.colorTokenGroups);
                        // Формулы зависимых цветов должны видеть уже новую палитру.
                        setActivePalette(nextPalette);
                        const nextTheme = nextDesignSystem.createThemeInstance({ includeExtraTokens });
                        if (!historicalMode) applyDraftChanges(nextTheme, snapshot.designSystem.name, '0.1.0');
                        setPaletteSession({
                            context: designSystemProjectId,
                            designSystem: nextDesignSystem,
                            theme: nextTheme,
                            tokens: definitions
                                .filter((token) => token.type === 'color')
                                .map((token) => ({ id: token.id, name: token.name, displayName: token.displayName })),
                            readOnly: snapshot.parameters.readOnly === true,
                        });
                        setPaletteState(nextPalette);
                        setPaletteError(snapshot.paletteError ?? null);
                        setTheme(nextTheme);
                        if (selectionRef.current && sectionData.current && paletteRepository.source === 'local') {
                            const read = ++localPaletteRead;
                            void paletteRepository.load(designSystemProjectId, controller.signal).then(
                                (next) => {
                                    if (controller.signal.aborted || read !== localPaletteRead) return;
                                    setActivePalette(next);
                                    setPaletteState(next);
                                    setPaletteError(null);
                                },
                                (error) => {
                                    if (!controller.signal.aborted && read === localPaletteRead)
                                        setPaletteError(error instanceof Error ? error : new Error(String(error)));
                                },
                            );
                        }
                    }
                    if (tokensChanged) {
                        observeTokenValueRevisions(designSystemProjectId, snapshot);
                        observeSubjectAddresses(
                            designSystemProjectId,
                            'palette',
                            snapshot.palette?.subjectRevisions ?? {},
                        );
                    }
                    if (componentsChanged) {
                        // Чтение краткого списка меняет только состав: данные компонентов в его снимке — кеш без
                        // подтверждённых правок, и замена загруженных экземпляров вернула бы на экран старые значения.
                        const merge = (current: Config[] | null, next: Config[]) =>
                            preservePendingComponents(
                                designSystemProjectId,
                                current,
                                componentsScope === 'index'
                                    ? keepLoadedComponents(current, next)
                                    : keepUnchangedComponents(current, next),
                            );
                        setComponents((current) => merge(current, nextDesignSystem.createAllComponentInstances()));
                        setComposeComponents((current) =>
                            merge(current, nextDesignSystem.createAllComposeComponentInstances()),
                        );
                    }
                };
                try {
                    const snapshot = selectionRef.current
                        ? await loadThemeShell(designSystemProjectId, controller.signal)
                        : await loadThemeEditor(designSystemProjectId, controller.signal);
                    const selectedBoundary = getDsReadBoundary(
                        designSystemProjectId.projectId,
                        designSystemProjectId.designSystemId,
                    );
                    historicalMode = historicalMode || Boolean(selectedBoundary?.versionId);
                    setActiveDraftContext(historicalMode ? null : designSystemProjectId);
                    if (controller.signal.aborted) return;
                    applySnapshot(snapshot, true, true);
                    if (selectionRef.current) {
                        const sections = new EditorSectionData(designSystemProjectId, snapshot, controller.signal);
                        // Только восстановление реально неподтверждённых правок нуждается в данных скрытой зоны.
                        const pendingTypes = new Set(
                            (historicalMode
                                ? []
                                : Object.values(pendingDraftTokens(snapshot.designSystem.name, '0.1.0'))
                            ).map((change) => change.type),
                        );
                        for (const zone of ['colors', 'typography', 'shapes'] as const) {
                            const types = sectionTokenTypes[zone] ?? [];
                            if (types.some((type) => pendingTypes.has(type)))
                                await sections.activate(zone as EditorSection);
                        }
                        if (controller.signal.aborted) return;
                        const session = new ThemeEditorSession({
                            context: designSystemProjectId,
                            snapshot: sections.currentSnapshot,
                            signal: controller.signal,
                            sections,
                            onSaved: (types, values) => recordDraftSave(designSystemProjectId, types, values),
                            onStatus: () => setAutosaveStatus(getDraftAutosaveStatus(designSystemProjectId)),
                            onSnapshot: (next, tokensChanged, componentsChanged, componentsScope) => {
                                applySnapshot(next, tokensChanged, componentsChanged, componentsScope);
                                if (
                                    selectionRef.current?.section === sections.activeSection &&
                                    selectionRef.current?.component === sections.activeComponent
                                ) {
                                    setSectionState({ key: currentSectionKey.current });
                                    setLoadedSectionArea(currentSectionAreaKey.current);
                                }
                            },
                            onDisposed: () => {
                                if (autosaveSession.current === session) autosaveSession.current = null;
                            },
                        });
                        sectionData.current = sections;
                        autosaveSession.current = session;
                        const loadSection = async () => {
                            const selected = selectionRef.current;
                            if (!selected || controller.signal.aborted) return;
                            const key = currentSectionKey.current;
                            const area = currentSectionAreaKey.current;
                            try {
                                await session.activateSection(selected.section, selected.component);
                                if (!controller.signal.aborted && currentSectionKey.current === key) {
                                    setSectionState({ key });
                                    setLoadedSectionArea(area);
                                }
                            } catch (error) {
                                if (!controller.signal.aborted && currentSectionKey.current === key)
                                    setSectionState({
                                        key,
                                        error: error instanceof Error ? error.message : 'Не удалось загрузить раздел',
                                    });
                            }
                        };
                        sectionLoader.current = loadSection;
                        await loadSection();
                        if (!historicalMode && !controller.signal.aborted) session.start();
                        return;
                    }
                    if (paletteRepository.source === 'local') {
                        try {
                            const localPalette = await paletteRepository.load(designSystemProjectId, controller.signal);
                            if (controller.signal.aborted) return;
                            setActivePalette(localPalette);
                            setPaletteState(localPalette);
                        } catch (error) {
                            if (controller.signal.aborted) return;
                            setPaletteError(error instanceof Error ? error : new Error(String(error)));
                        }
                    }
                    if (!historicalMode) {
                        const session = new ThemeEditorSession({
                            context: designSystemProjectId,
                            snapshot,
                            signal: controller.signal,
                            onSaved: (types, values) => recordDraftSave(designSystemProjectId, types, values),
                            onStatus: () => setAutosaveStatus(getDraftAutosaveStatus(designSystemProjectId)),
                            onSnapshot: applySnapshot,
                            onDisposed: () => {
                                if (autosaveSession.current === session) autosaveSession.current = null;
                            },
                        });
                        autosaveSession.current = session;
                        session.start();
                    }
                } catch (error) {
                    if (!controller.signal.aborted) {
                        setLoadError(loadErrorFor(error));
                        console.error('[useDesignSystem] Не удалось загрузить тему', error);
                    }
                }
                return;
            }
            // Редактор открывается только в контексте темы: загрузки по имени и версии ДС больше нет.
            setActiveDraftContext(null);
        };

        loadDesignSystems();
        return () => {
            controller.abort();
            sectionLoader.current = undefined;
            sectionData.current = undefined;
            setActivePalette(null);
            setPaletteSession(null);
        };
    }, [designSystemProjectId, includeExtraTokens, reloadTrigger, autosaveContextKey]);

    const reload = useCallback(() => {
        if (typeof designSystemProjectId === 'object')
            notifyEditorDataInvalidated(designSystemProjectId, new Set(['all']));
        if (sectionData.current) {
            sectionData.current.invalidate(new Set(['all']));
            invalidateEditorReads(typeof designSystemProjectId === 'object' ? designSystemProjectId : undefined);
            void sectionLoader.current?.();
        } else setReloadTrigger({});
    }, [designSystemProjectId]);
    const retryAutosave = useCallback(() => {
        autosaveSession.current?.retryFailed();
        if (typeof designSystemProjectId === 'object') retryDraftAutosave(designSystemProjectId);
    }, [designSystemProjectId]);
    const setPalette = useCallback(
        (next: ThemePalette) => {
            if (next.tenantId !== tenantRef.current) return;
            sectionData.current?.acceptPalette(next);
            if (typeof designSystemProjectId === 'object')
                observeSubjectAddresses(designSystemProjectId, 'palette', next.subjectRevisions ?? {});
            setActivePalette(next);
            setPaletteState(next);
            setPaletteError(null);
        },
        [designSystemProjectId],
    );
    /** Загружает компонент (без имени — индекс компонентов) вне раздела компонентов: канвас «Цвета». */
    const loadComponent = useCallback(
        (name?: string, force?: boolean) => autosaveSession.current?.loadComponent(name, force) ?? Promise.resolve(),
        [],
    );
    const refreshChanges = useCallback(async (changes: DraftRefreshChange[], options?: DraftRefreshOptions) => {
        const session = autosaveSession.current;
        if (!session) return Promise.reject(new Error('Редактор черновика недоступен'));
        try {
            await session.refreshChanges(changes, options);
        } finally {
            // Локальная отмена не проходит через автосохранение и может не получить SSE-эхо.
            setRefreshRevision((revision) => revision + 1);
        }
    }, []);

    return {
        refreshRevision,
        designSystem,
        theme,
        components,
        hasConfiguredComponents,
        hasComposeComponents,
        composeComponents,
        tokenDefinitions,
        colorTokenGroups,
        palette,
        paletteError,
        setPalette,
        incompleteTokenIds,
        loadError,
        ...sectionStatus({
            selected: Boolean(designSystemProjectId && selection),
            componentSection: selection?.section === 'components',
            sectionReady: sectionState?.key === sectionKey,
            error: sectionState?.key === sectionKey ? sectionState.error : undefined,
            areaLoaded: loadedSectionArea === sectionAreaKey,
        }),
        reload,
        autosaveStatus,
        autosaveErrorMessage: autosaveStatus === 'error' ? autosaveErrorMessage : undefined,
        lastSavedAt: lastSave?.key === autosaveContextKey ? lastSave.time : undefined,
        retryAutosave,
        refreshChanges,
        loadComponent,
    };
};
