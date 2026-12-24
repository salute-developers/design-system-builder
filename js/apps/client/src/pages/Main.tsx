import { EditorRailItems, editorSectionLabels } from '../features/themeEditor/EditorRailItems';
import { getDsReadBoundary } from '../api/dsReadBoundary';
import { ComposePreviewHostProvider } from '../composePreview/ComposePreviewHost';
import { isComposePreviewEnvironmentSupported } from '../composePreview/environment';
import { useCorePreview } from '../composePreview/useCorePreview';
import { authService } from '../api/authService';
import { useCoreCompatibility } from '../hooks/useCoreCompatibility';
import '../styles/core-compatibility.css';
import { useChangedTokenNames } from '../features/versionJournal/useChangedTokenNames';
import { useCallback, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { Outlet, useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { IconFolderOutline } from '@salutejs/plasma-icons';
import styles from '@salutejs/plasma-themes/css/plasma_infra.module.css';
import { isDebugMode, isComponentEditorEnabled } from '../utils';
import { useDesignSystem, useForceRerender } from '../hooks';
import { Debug } from './Debug';
import { EditorBody, EditorCanvas, MainItems, Root, StyledIconButton } from './Main.styles';
import { BuilderHierarchyBar, BuilderIconRail } from '../components/BuilderShell/BuilderShell';
import { ThemeSwitcher } from '../components/BuilderShell/ThemeSwitcher';
import { can } from '../features/projectPermissions';
import type { ProjectRole } from '../modules/projects/domain/project';
import { all, any, choose, Visible } from '../components/rendering';
import { StyledSpinner as EditorLoadingSpinner } from '../components/EditorLoading/EditorLoading.styles';
import { ComponentsSectionSkeleton } from './components/ComponentsSectionSkeleton';

import { AutosaveIndicator } from '../components/AutosaveIndicator';
import { EditorToolbar } from '../features/themeEditor/EditorToolbar';
import { useJournal, useReloadAfterAutosave } from '../features/versionJournal/useJournal';
import { editorSection as toEditorSection } from '../features/themeEditor/editorSections';
import { useJournalSummary } from '../features/versionJournal/useJournalSummary';
import { AiChatPanel, type EditorFocus, EditorFocusProvider, isAiChatDraftView } from '../features/aiChat';
import type { AiScreenContext } from '../api/aiChat';
import { requestEditorDataRefresh } from '../api/draftInvalidationStream';
import { parseComponentRoute } from '../composePreview/composeComponents';
import { isAiChatEnabled } from '../utils/featureFlags';
const loadErrorMessages = {
    forbidden: 'Нет доступа',
    'not-found': 'Тема недоступна',
    failed: 'Не удалось загрузить тему',
} as const;
/** Разделы редактора, которые понимает контекст экрана ИИ-чата. */
const aiSections = new Set(['colors', 'typography', 'shapes', 'palette', 'components']);

export const Main = () => {
    const navigate = useNavigate();
    const [searchParams] = useSearchParams();
    const editorVersionId = searchParams.get('versionId') ?? undefined;
    const editorVersion = searchParams.get('version') ?? undefined;
    const location = useLocation();
    const [requestedPath, setRequestedPath] = useState<string>();
    const [aiChatOpen, setAiChatOpen] = useState(false);
    const isSectionSwitching = all(requestedPath, requestedPath !== location.pathname);
    const currentPath = (isSectionSwitching ? requestedPath! : location.pathname).split('/').filter(Boolean);
    useLayoutEffect(() => {
        if (requestedPath === location.pathname) setRequestedPath(undefined);
    }, [location.pathname, requestedPath]);

    // TODO: Временное решение для обновления
    const [updated, rerender] = useForceRerender();
    const { designSystemProjectId, projectId, designSystemId, tenantId } = useParams();
    const editorContext = useMemo(
        () =>
            Boolean(projectId && designSystemId && tenantId)
                ? {
                      projectId: projectId!,
                      designSystemId: designSystemId!,
                      tenantId: tenantId!,
                      versionId: editorVersionId,
                  }
                : undefined,
        // Корневое чтение разрешает semver из URL; его смена тоже начинает новую загрузку темы.
        [projectId, designSystemId, tenantId, editorVersionId, editorVersion],
    );

    const editorSection = currentPath[editorContext ? 6 : 3];
    const editorSectionLabel = editorSectionLabels[editorSection] ?? 'Редактор';
    /** Экраны токенов и палитра сами показывают загрузку скелетонами и ошибку загрузки с «Повторить». */
    const ownsSectionStates =
        Boolean(editorContext) && ['palette', 'colors', 'typography', 'shapes', 'icons'].includes(editorSection);
    /** Раздел компонентов на время загрузки показывает свой скелетон вместо общего спиннера. */
    const componentsSkeleton = Boolean(editorContext) && editorSection === 'components';
    const sectionSelection = useMemo(
        () => ({
            section: toEditorSection(editorSection),
            component: editorSection === 'components' ? currentPath[7] : undefined,
        }),
        [editorSection, currentPath[7]],
    );
    /** Выбор на открытом экране для ИИ-чата; в ref, чтобы смена выбора не перерисовывала редактор. */
    const editorFocus = useRef<EditorFocus | undefined>(undefined);
    const reportEditorFocus = useCallback((focus: EditorFocus | undefined) => {
        editorFocus.current = focus;
    }, []);
    const getAiContext = useCallback((): AiScreenContext => {
        const section = aiSections.has(editorSection) ? (editorSection as AiScreenContext['section']) : 'other';
        const focus = editorFocus.current;
        const routeComponent = sectionSelection.component
            ? { name: parseComponentRoute(sectionSelection.component).name }
            : undefined;
        return {
            section,
            tenantId,
            token: section === 'components' ? undefined : focus?.token,
            // Пока грузится другой компонент, фокус ещё от прежнего: берём его, только если имя совпадает с адресом.
            component:
                section === 'components'
                    ? focus?.component && (!routeComponent || focus.component.name === routeComponent.name)
                        ? focus.component
                        : routeComponent
                    : undefined,
        };
    }, [editorSection, sectionSelection.component, tenantId]);
    const themeEditorPath = `/projects/${projectId}/design-systems/${designSystemId}/themes/${tenantId}/colors`;
    const {
        designSystem,
        theme,
        components,
        composeComponents,
        incompleteTokenIds,
        tokenDefinitions,
        colorTokenGroups,
        loadError,
        sectionLoading,
        sectionError,
        componentLoading,
        componentError,
        hasConfiguredComponents,
        hasComposeComponents,
        reload,
        loadComponent,
        palette,
        paletteError,
        setPalette,
        autosaveStatus,
        autosaveErrorMessage,
        lastSavedAt,
        retryAutosave,
        refreshChanges,
        refreshRevision,
    } = useDesignSystem(editorContext, true, sectionSelection);
    const editorParameters = designSystem?.getParameters();
    const boundary = editorContext
        ? getDsReadBoundary(editorContext.projectId, editorContext.designSystemId)
        : undefined;
    const navigationVersionId = editorVersionId ?? boundary?.versionId;
    const composeSupported = useMemo(() => isComposePreviewEnvironmentSupported(), []);
    // Раздел «Компоненты» показываем, если к ДС привязан хотя бы один компонент. Пока тема грузится, кнопка видна
    // вместе с остальными: иначе она появляется с задержкой и сдвигает нижние кнопки.
    const hasComponents = all(isComponentEditorEnabled(), any(hasConfiguredComponents, !designSystem));
    const preloadCompose = all(
        editorContext,
        !loadError,
        isComponentEditorEnabled(),
        composeSupported,
        any(!designSystem, hasComposeComponents),
    );
    const composePreview = useCorePreview('compose', editorContext, preloadCompose);
    const themeEditorSearch = navigationVersionId ? `?${new URLSearchParams({ versionId: navigationVersionId })}` : '';

    // Режим редактирования — когда в URL выбрана конкретная тема дизайн-системы
    const isEditingDesignSystem = Boolean(editorContext);
    const isReadOnly = editorParameters?.readOnly === true;
    const isPublicView = boundary?.accessMode === 'public';
    const aiChatAvailable = all(
        isAiChatEnabled(),
        !isPublicView,
        isAiChatDraftView({
            versionId: editorVersionId,
            version: editorVersion,
            boundaryVersionId: boundary?.versionId,
            readOnly: editorParameters?.readOnly,
        }),
    );
    const projectReadContext = choose(all(designSystem, !loadError, !isPublicView), undefined, editorContext);
    const compatibility = useCoreCompatibility(projectReadContext);
    // Режим просмотра проектов — есть только projectId, дизайн-система не выбрана
    const isHome = !isEditingDesignSystem;
    const isEditorLoading = all(editorContext, !designSystem, !loadError);
    const sectionPending = !loadError && any(isSectionSwitching, isEditorLoading, sectionLoading);
    const journalComponents = useMemo(() => designSystem?.getComponentsData() ?? [], [designSystem]);
    const journalOpen = ['changes', 'versions'].includes(editorSection);
    const editorJournal = useJournal(
        projectReadContext,
        journalComponents,
        `${editorParameters?.draftId}:${editorParameters?.draftRevision}`,
        editorParameters?.readOnly !== false,
        journalOpen,
    );
    useReloadAfterAutosave(autosaveStatus, editorJournal.notifyChanged);
    const summaryCursor = `${editorParameters?.draftId}:${editorParameters?.draftRevision}:${lastSavedAt}:${refreshRevision}`;
    const changedTokenNames = useChangedTokenNames(
        projectReadContext,
        tokenDefinitions,
        summaryCursor,
        ['colors', 'shapes', 'typography'].includes(editorSection),
    );
    const journalHasTotal = all(journalOpen, !editorJournal.error, editorJournal.total !== undefined);
    const summaryNeeded = all(
        designSystem,
        any(!journalOpen, editorJournal.error, all(!editorJournal.loading, !journalHasTotal)),
    );
    const journalSummary = useJournalSummary(
        projectReadContext,
        `${summaryCursor}:${choose(all(summaryNeeded, journalOpen), '', editorJournal.readAt ?? '')}`,
        summaryNeeded,
    );
    const journalTotal = choose(journalHasTotal, journalSummary.total, editorJournal.total!);
    const journalCountError = choose(journalHasTotal, journalSummary.error, false);
    const reloadJournalAfterRevert = useCallback(async () => {
        await editorJournal.reloadChecked();
    }, [editorJournal.reloadChecked]);
    const onClickPanelButton = (path: string) => {
        if (path === '') {
            navigate('/', {
                replace: true,
            });
            return;
        }

        // Раздел идёт сразу после версии, а у разделов могут быть вложенные сегменты
        // (например выбранный компонент в /components/:componentName) — строим путь от версии,
        // чтобы при переключении раздела они сбрасывались.
        const newPath = `/projects/${editorContext?.projectId}/design-systems/${editorContext?.designSystemId}/themes/${editorContext?.tenantId}/${path}`;
        setRequestedPath(newPath !== location.pathname ? newPath : undefined);
        navigate(`${newPath}${themeEditorSearch}`, {
            replace: true,
        });
    };
    const onHomeClick = () => {
        if (isHome) {
            return;
        }
        if (editorContext) {
            navigate(`/projects/${editorContext.projectId}/design-systems/${editorContext.designSystemId}`, {
                replace: true,
            });
        } else if (designSystemProjectId) {
            navigate(`/${designSystemProjectId}`, {
                replace: true,
            });
        }
        rerender(null);
    };

    return (
        <Root className={styles.dark} grayTone="warmGray" themeMode="dark">
            <div className="builder-shell-gradient" aria-hidden="true" />
            <BuilderIconRail
                testId="editor-rail"
                projectName={editorParameters?.projectName}
                main={
                    <MainItems>
                        {!editorContext && !loadError ? (
                            <>
                                <StyledIconButton
                                    className={`builder-rail-button ${isHome ? 'is-active' : ''}`}
                                    selected={isHome}
                                    onClick={onHomeClick}
                                >
                                    <IconFolderOutline size="xs" color="inherit" />
                                </StyledIconButton>
                            </>
                        ) : null}
                        {isEditingDesignSystem && !loadError && (
                            <EditorRailItems
                                activeSection={editorSection}
                                hasComponents={hasComponents}
                                publicView={isPublicView}
                                settingsAvailable={authService.isAuthenticated()}
                                settingsDisabled={isEditorLoading}
                                hasCompatibilityProblems={Boolean(compatibility.report?.blockingCount)}
                                onNavigate={(section) => {
                                    if (section !== 'documentation') {
                                        onClickPanelButton(section);
                                        return;
                                    }
                                    const params = new URLSearchParams(themeEditorSearch);
                                    params.set('themeId', editorContext!.tenantId);
                                    navigate(
                                        `/projects/${projectId}/design-systems/${designSystemId}/documentation/design.md?${params}`,
                                        {
                                            replace: true,
                                            state: {
                                                hasComponents,
                                                blockingCount: compatibility.report?.blockingCount,
                                            },
                                        },
                                    );
                                }}
                            />
                        )}
                    </MainItems>
                }
            />
            <EditorBody>
                {Boolean(editorContext) && !loadError ? (
                    <>
                        <BuilderHierarchyBar
                            title={editorSectionLabel}
                            projectName={editorParameters?.projectName ?? 'Проект'}
                            projectId={isPublicView ? undefined : projectId}
                            ariaLabel="Навигация темы"
                            rootless
                            loading={isEditorLoading}
                            breadcrumbSegments={[
                                ...(!isPublicView
                                    ? [
                                          {
                                              label: editorParameters?.projectName ?? 'Проект',
                                              to: `/projects/${projectId}`,
                                          },
                                      ]
                                    : []),
                                {
                                    label: designSystem?.getName() ?? 'Дизайн-система',
                                    to: `/projects/${projectId}/design-systems/${designSystemId}${themeEditorSearch}`,
                                },
                                {
                                    label: theme?.getName() ?? 'Тема',
                                    to: `${themeEditorPath}${themeEditorSearch}`,
                                    render: designSystem && editorContext && (
                                        <ThemeSwitcher
                                            context={{ ...editorContext, versionId: navigationVersionId }}
                                            currentName={theme?.getName() ?? 'Тема'}
                                            canCreate={
                                                !editorVersionId &&
                                                designSystem?.getParameters()?.readOnly === false &&
                                                can(
                                                    (designSystem.getParameters()?.effectiveRole ??
                                                        'viewer') as ProjectRole,
                                                    'tenants:write',
                                                )
                                            }
                                        />
                                    ),
                                },
                            ]}
                            action={
                                isEditorLoading ? null : editorContext ? (
                                    <EditorToolbar
                                        context={{ ...editorContext, versionId: navigationVersionId }}
                                        publishedOnly={isPublicView}
                                        draftId={editorParameters?.draftId}
                                        selectedVersion={designSystem?.getVersion()}
                                        mcpVersion={
                                            designSystem && (!editorVersionId || designSystem.getVersion())
                                                ? navigationVersionId
                                                    ? designSystem.getVersion()!
                                                    : 'draft'
                                                : undefined
                                        }
                                        onToggleAssistant={
                                            aiChatAvailable ? () => setAiChatOpen((open) => !open) : undefined
                                        }
                                        onOpenChanges={() => onClickPanelButton('changes')}
                                        journalTotal={journalTotal}
                                        journalCountError={journalCountError}
                                        status={
                                            <>
                                                {Boolean(
                                                    editorContext &&
                                                    !editorContext?.versionId &&
                                                    editorParameters?.readOnly === false,
                                                ) ? (
                                                    <>
                                                        <AutosaveIndicator
                                                            status={autosaveStatus}
                                                            errorMessage={autosaveErrorMessage}
                                                            retry={retryAutosave}
                                                            lastSavedAt={lastSavedAt}
                                                        />
                                                    </>
                                                ) : null}
                                                {isReadOnly && editorSection !== 'components' && (
                                                    <span className="editor-readonly-badge" role="status">
                                                        Только просмотр
                                                    </span>
                                                )}
                                            </>
                                        }
                                    />
                                ) : null
                            }
                        />
                    </>
                ) : null}
                <EditorCanvas>
                    <ComposePreviewHostProvider
                        scope={JSON.stringify([
                            composePreview.key,
                            composePreview.coreRelease?.releaseId,
                            composePreview.buildId,
                        ])}
                        pluginUrl={preloadCompose ? composePreview.pluginUrl : undefined}
                        coreRelease={composePreview.coreRelease}
                        loading={composePreview.loading}
                        error={composePreview.error}
                        preload={preloadCompose}
                    >
                        {loadError ? (
                            <div className="editor-load-error" role="alert">
                                <h1>{loadErrorMessages[loadError]}</h1>
                                {loadError === 'not-found' && (
                                    <p>Проверьте ссылку или войдите, если у вас есть доступ.</p>
                                )}
                                <div className="editor-load-error-actions">
                                    <button className="ps-button" type="button" onClick={reload}>
                                        Повторить
                                    </button>
                                    {!authService.isAuthenticated() &&
                                        (loadError === 'not-found' || loadError === 'forbidden') && (
                                            <button
                                                className="ps-button"
                                                type="button"
                                                onClick={() =>
                                                    navigate(
                                                        `/login?returnTo=${encodeURIComponent(location.pathname + location.search)}`,
                                                    )
                                                }
                                            >
                                                Войти
                                            </button>
                                        )}
                                </div>
                            </div>
                        ) : componentsSkeleton && sectionPending ? (
                            <ComponentsSectionSkeleton />
                        ) : !ownsSectionStates && sectionPending ? (
                            <div
                                className="editor-section-loading"
                                role="status"
                                aria-label={isEditorLoading ? 'Загружаем тему…' : 'Открываем раздел'}
                            >
                                <EditorLoadingSpinner aria-hidden="true" />
                            </div>
                        ) : sectionError && !ownsSectionStates ? (
                            <div role="alert">
                                Не удалось загрузить раздел{' '}
                                <button type="button" onClick={reload}>
                                    Повторить
                                </button>
                            </div>
                        ) : (
                            <EditorFocusProvider value={reportEditorFocus}>
                                <Outlet
                                    context={{
                                        projectName: editorParameters?.projectName ?? designSystem?.getName(),
                                        projectId: projectId ?? designSystemProjectId,
                                        designSystem,
                                        theme,
                                        components,
                                        composeComponents,
                                        updated,
                                        rerender,
                                        reload,
                                        loadComponent,
                                        componentLoading,
                                        componentError,
                                        palette,
                                        paletteError,
                                        setPalette,
                                        tokenDefinitions,
                                        colorTokenGroups,
                                        incompleteTokenIds,
                                        editorContext,
                                        autosaveStatus,
                                        editorJournal: { ...editorJournal, reloadChecked: reloadJournalAfterRevert },
                                        changedTokenNames,
                                        refreshChanges,
                                        sectionError,
                                        // Тема ещё не загружена целиком: экраны токенов и палитра показывают свои скелетоны.
                                        sectionPending,
                                    }}
                                />
                            </EditorFocusProvider>
                        )}
                    </ComposePreviewHostProvider>
                </EditorCanvas>
                {!loadError && incompleteTokenIds.length > 0 ? (
                    <>
                        <div role="alert">
                            В теме отсутствуют значения {incompleteTokenIds.length} токенов. Редактор не смешивает их со
                            значениями другой темы.
                        </div>
                    </>
                ) : null}
            </EditorBody>
            {isAiChatEnabled() && !isPublicView && editorContext ? (
                // Панель скрывается, а не размонтируется: закрытие не теряет разговор и остановку хода при выходе.
                <AiChatPanel
                    key={`${editorContext.projectId}:${editorContext.designSystemId}`}
                    // В опубликованной версии и черновике только для просмотра панель скрыта, но разговор той же DS сохраняется.
                    open={aiChatOpen && aiChatAvailable}
                    projectId={editorContext.projectId}
                    designSystemId={editorContext.designSystemId}
                    getContext={getAiContext}
                    onClose={() => setAiChatOpen(false)}
                    // Страховка потока инвалидации: после хода с записью открытый редактор перечитывает данные.
                    onTurnWrote={() => requestEditorDataRefresh(editorContext)}
                />
            ) : null}
            {Boolean(isEditingDesignSystem && !loadError && !isReadOnly && isDebugMode()) ? (
                <>
                    <Debug
                        designSystem={designSystem}
                        theme={theme}
                        components={components}
                        rerender={rerender}
                        reload={reload}
                    />
                </>
            ) : null}
        </Root>
    );
};
