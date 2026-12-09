import { EditorRailItems } from '../../features/themeEditor/EditorRailItems';
import { MainItems } from '../../pages/Main.styles';
import { authService } from '../../api/authService';
import { isComponentEditorEnabled } from '../../utils';
import { Visible } from '../../components/rendering';
import { useEffect, useMemo, useState, useSyncExternalStore } from 'react';
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { FileTextOutline } from '@salutejs/sdds-icons/16';
import { BuilderHierarchyBar, BuilderIconRail } from '../../components/BuilderShell/BuilderShell';
import { EditorToolbar } from '../../features/themeEditor/EditorToolbar';
import { AutosaveIndicator } from '../../components/AutosaveIndicator';
import { useVersionList } from '../../features/versionJournal/useVersionList';
import { useJournalSummary } from '../../features/versionJournal/useJournalSummary';
import { AiChatPanel } from '../../features/aiChat';
import { isAiChatEnabled } from '../../utils/featureFlags';
import { Modal } from '../../components/Overlay/Overlay';
import { useLoad } from '../../shared/data/useLoad';
import { http } from '../../api/http';
import type { DsReadBoundary } from '../../api/dsReadBoundary';
import { projectsApi } from '../projects/data/projectsApi';
import { can } from '../projects/domain/permissions';
import type { DesignSystem } from '../designSystems/domain/designSystem';
import { subscribeToDraftInvalidations } from '../../api/draftInvalidationStream';
import { DocumentSession } from './DocumentSession';
import { documentRepository } from './documentRepository';
import { MarkdownEditor } from './MarkdownEditor';
import { DocumentPanes } from './DocumentPanes';
import { DocumentConflictDialog } from './DocumentConflictDialog';
import { useDocumentNavigationGuard } from './useDocumentNavigationGuard';
import './documentation.css';

function readPublicationId(header: unknown, designSystemId: string, version: string | undefined) {
    if (typeof header !== 'string' || !version || version === 'draft') return undefined;
    try {
        const boundary = JSON.parse(header) as DsReadBoundary | null;
        if (boundary?.designSystemId === designSystemId && boundary.version === version) {
            return typeof boundary.versionId === 'string' ? boundary.versionId : undefined;
        }
    } catch {
        // Без подтверждённой границы сводка публикации не запрашивается.
    }
}

/** Документ имеет собственное состояние и открывается без загрузки токенов или обязательной темы. */
export default function DocumentationPage() {
    const { projectId = '', designSystemId = '' } = useParams();
    const [search] = useSearchParams();
    const location = useLocation();
    const navigate = useNavigate();
    const versionId = search.get('versionId') ?? undefined;
    const version = search.get('version') ?? undefined;
    const publishedSelection = !!versionId || ![undefined, 'draft'].includes(version);
    const root = `/api/projects/${projectId}/design-systems/${designSystemId}`;
    const system = useLoad(
        async (signal) => {
            const response = await http.get<DesignSystem>(root, {
                signal,
                params: versionId ? { versionId, ...(version ? { version } : {}) } : { version: version ?? 'draft' },
            });
            return {
                ...response.data,
                publicationId: readPublicationId(response.headers?.['x-ds-read-context'], designSystemId, version),
            };
        },
        [projectId, designSystemId, versionId, version],
        `documentation-system:${projectId}:${designSystemId}:${versionId ?? version ?? 'draft'}`,
    );
    const draftId = system.data?.draftId ?? undefined;
    const systemReady = !!system.data;
    const project = useLoad((signal) => projectsApi.get(projectId, signal), [projectId], `project:${projectId}`);
    const repository = useMemo(
        () => documentRepository(projectId, designSystemId, versionId, version),
        [projectId, designSystemId, versionId, version],
    );
    const session = useMemo(() => new DocumentSession(repository), [repository]);
    const state = useSyncExternalStore(session.subscribe, session.snapshot);
    const [editingSession, setEditingSession] = useState<DocumentSession>();
    const [showPreview, setShowPreview] = useState(false);
    const [aiChatOpen, setAiChatOpen] = useState(false);
    useDocumentNavigationGuard(session);
    useEffect(() => {
        session.activate();
        return () => session.dispose();
    }, [session]);
    useEffect(() => {
        // Фиксируем границу до первого GET документа; последующие metadata reload
        // не меняют согласованную основу уже открытой сессии.
        if (systemReady) void session.load(draftId);
    }, [session, systemReady]);
    const writable =
        project.data?.status === 'active' &&
        !publishedSelection &&
        !state.base?.readOnly &&
        can(project.data?.effectiveRole ?? 'viewer', 'designSystems:write');
    const editing = writable && editingSession === session;
    const shownMode = editing ? (showPreview ? 'split' : 'editor') : 'preview';
    const save = async (operation = () => session.save()) => {
        await operation();
        if (!session.dirty && !session.snapshot().error) setEditingSession(undefined);
    };
    const cancel = () => {
        setEditingSession(undefined);
        void session.discard();
    };
    const resolvedVersionId =
        versionId ?? (state.base?.readOnly ? state.base.versionId : undefined) ?? system.data?.publicationId;
    const context = useMemo(
        () => ({ projectId, designSystemId, tenantId: '', versionId: resolvedVersionId }),
        [projectId, designSystemId, resolvedVersionId],
    );
    useEffect(() => {
        if (publishedSelection || state.base?.readOnly || !draftId) return;
        const controller = new AbortController();
        void subscribeToDraftInvalidations({
            context,
            draftId: state.base?.versionId ?? draftId,
            // Метаданные и документ читаются независимо. Нулевой курсор — безопасная
            // нижняя граница: сервер сверяет состояние, даже если metadata GET был новее документа.
            draftRevision: 0,
            signal: controller.signal,
            received: (event) => {
                if (event.scopes.some((scope) => scope === 'documentation' || scope === 'all')) void session.refresh();
            },
        });
        return () => controller.abort();
    }, [context, publishedSelection, draftId, state.base?.versionId, state.base?.readOnly, session]);
    const dsRoot = `/projects/${projectId}/design-systems/${designSystemId}`;
    const themeId =
        system.data?.themePreviews.find((theme) => theme.tenantId === search.get('themeId'))?.tenantId ??
        system.data?.themePreviews[0]?.tenantId;
    const navigation = location.state as { hasComponents?: boolean; blockingCount?: number } | null;
    const themeSearch = new URLSearchParams(location.search);
    themeSearch.delete('themeId');
    const suffix = themeSearch.size ? `?${themeSearch}` : '';
    const journal = useJournalSummary(
        context,
        state.base?.editToken,
        systemReady && (!publishedSelection || !!resolvedVersionId),
    );
    const aiChatAvailable = isAiChatEnabled() && writable;
    const { versions } = useVersionList(context, draftId, false, !!versionId);
    const publishedVersion = versions.find((item) => item.id === versionId)?.version;
    const mcpVersion = publishedSelection ? (versionId ? publishedVersion : version) : 'draft';
    const loadError = state.error ?? (system.error ? 'Не удалось загрузить дизайн-систему.' : undefined);
    const loadFailed = !state.base && !!loadError;
    return (
        <div
            className="builder-shell document-shell"
            onKeyDown={(event) => {
                if (editing && (event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
                    event.preventDefault();
                    void save();
                }
            }}
        >
            <div className="builder-shell-gradient" aria-hidden="true" />
            <BuilderIconRail
                testId="editor-rail"
                projectName={system.data?.projectName}
                main={
                    <MainItems>
                        <EditorRailItems
                            activeSection="documentation"
                            hasTheme={!!themeId}
                            hasComponents={isComponentEditorEnabled() && navigation?.hasComponents !== false}
                            settingsAvailable={authService.isAuthenticated()}
                            hasCompatibilityProblems={!!navigation?.blockingCount}
                            onNavigate={(section) => {
                                if (section === 'documentation') return;
                                const path = themeId ? `${dsRoot}/themes/${themeId}/${section}` : `${dsRoot}/settings`;
                                navigate(`${path}${suffix}`, { replace: true });
                            }}
                        />
                    </MainItems>
                }
            />
            <main className="builder-main document-main">
                <BuilderHierarchyBar
                    title="Документация"
                    rootless
                    breadcrumbSegments={[
                        {
                            label: project.data?.name ?? system.data?.projectName ?? 'Проект',
                            to: `/projects/${projectId}`,
                        },
                        { label: system.data?.name ?? 'Дизайн-система', to: dsRoot },
                    ]}
                    action={
                        <EditorToolbar
                            context={context}
                            draftId={draftId}
                            selectedVersion={version}
                            mcpVersion={mcpVersion}
                            journalTotal={journal.total}
                            journalCountError={journal.error}
                            changesDisabled={!themeId}
                            onOpenChanges={() => navigate(`${dsRoot}/themes/${themeId}/changes${suffix}`)}
                            onToggleAssistant={aiChatAvailable ? () => setAiChatOpen((value) => !value) : undefined}
                            status={
                                <Visible when={writable}>
                                    <AutosaveIndicator
                                        status={
                                            state.saving
                                                ? 'saving'
                                                : state.error
                                                  ? 'error'
                                                  : session.dirty
                                                    ? 'pending'
                                                    : 'saved'
                                        }
                                        pendingLabel="Есть несохранённые изменения. Нажмите «Сохранить»."
                                        errorMessage={state.error}
                                        retry={() => void save(() => (state.retry ? session.retry() : session.save()))}
                                        lastSavedAt={state.base ? Date.parse(state.base.updatedAt) : undefined}
                                    />
                                </Visible>
                            }
                        />
                    }
                />
                <div className="document-workspace">
                    <aside className="document-files" aria-label="Файлы документации">
                        <header className="tw-tree-header">
                            <h2 className="tw-tree-header-title">Документация</h2>
                        </header>
                        <Visible when={!!state.base || state.loading}>
                            <button className="is-active" aria-current="page">
                                <FileTextOutline />
                                <span>DESIGN.md</span>
                            </button>
                        </Visible>
                        <Visible when={!state.base && !state.loading}>
                            <p>Документов пока нет</p>
                        </Visible>
                    </aside>
                    <section className="document-center" aria-label="Документ DESIGN.md">
                        {state.loading && !loadFailed ? (
                            <p className="document-empty" role="status">
                                Загрузка документа…
                            </p>
                        ) : loadFailed ? (
                            <div className="document-empty">
                                <p role="alert">{loadError}</p>
                                <Visible when={!!state.retry}>
                                    <button onClick={() => void save(() => session.retry())}>
                                        Повторить прежний запрос
                                    </button>
                                </Visible>
                                <Visible when={!state.retry}>
                                    <button onClick={() => void (systemReady ? session.load() : system.reload())}>
                                        Повторить загрузку
                                    </button>
                                </Visible>
                            </div>
                        ) : !state.base ? (
                            <div className="document-empty">
                                <h1>Документация дизайн-системы</h1>
                                <p>Файл DESIGN.md хранит назначение, принципы и правила использования.</p>
                                <Visible when={writable}>
                                    <button
                                        className="primary"
                                        disabled={state.saving || !draftId}
                                        onClick={() => void session.create(draftId!)}
                                    >
                                        Добавить DESIGN.md
                                    </button>
                                </Visible>
                                <Visible when={publishedSelection}>
                                    <p>В выбранной версии документа ещё нет.</p>
                                </Visible>
                            </div>
                        ) : (
                            <>
                                <header className="document-header">
                                    <h1>DESIGN.md</h1>
                                    <span role="status">
                                        {state.saving
                                            ? 'Сохранение…'
                                            : state.error
                                              ? 'Не сохранено'
                                              : session.dirty
                                                ? 'Есть несохранённые изменения'
                                                : (state.notice ?? 'Сохранено')}
                                    </span>
                                    <div className="document-header-actions">
                                        <Visible when={writable && !editing}>
                                            <button
                                                onClick={() => {
                                                    setShowPreview(false);
                                                    setEditingSession(session);
                                                }}
                                            >
                                                Редактировать
                                            </button>
                                        </Visible>
                                        <Visible when={editing}>
                                            <button
                                                disabled={state.saving || !!state.dialog || !!state.move}
                                                onClick={cancel}
                                            >
                                                Отменить
                                            </button>
                                            <button
                                                className="primary"
                                                disabled={
                                                    state.saving || !!state.dialog || !!state.move || !session.dirty
                                                }
                                                onClick={() => void save()}
                                            >
                                                Сохранить
                                            </button>
                                        </Visible>
                                    </div>
                                    <Visible when={!writable}>
                                        <span>Только чтение</span>
                                    </Visible>
                                </header>
                                <Visible when={!!state.error}>
                                    <div className="document-message" role="alert">
                                        {state.error}
                                        <Visible when={!!state.retry}>
                                            <button onClick={() => void save(() => session.retry())}>
                                                Повторить прежний запрос
                                            </button>
                                        </Visible>
                                    </div>
                                </Visible>
                                <Visible when={!!state.serverChanged}>
                                    <div className="document-message">
                                        На сервере есть изменения. Они будут сверены при сохранении.
                                    </div>
                                </Visible>
                                <DocumentPanes mode={shownMode} content={state.content}>
                                    <Visible when={editing}>
                                        <div className="document-editor-pane">
                                            <MarkdownEditor
                                                value={state.content}
                                                onChange={(value) => session.edit(value)}
                                                onSave={() => void save()}
                                                disabled={!!state.dialog || !!state.move}
                                                preview={showPreview}
                                                onTogglePreview={() => setShowPreview((value) => !value)}
                                            />
                                        </div>
                                    </Visible>
                                </DocumentPanes>
                            </>
                        )}
                    </section>
                    <Visible when={isAiChatEnabled()}>
                        <AiChatPanel
                            key={`${projectId}:${designSystemId}`}
                            projectId={projectId}
                            designSystemId={designSystemId}
                            open={aiChatOpen && aiChatAvailable}
                            onClose={() => setAiChatOpen(false)}
                            getContext={() => ({ section: 'other', tenantId: themeId })}
                        />
                    </Visible>
                </div>
            </main>
            {state.dialog && (
                <DocumentConflictDialog
                    key={state.dialog.remote.editToken + state.dialog.purpose}
                    dialog={state.dialog}
                    saving={state.saving}
                    error={state.error}
                    onCancel={() => session.cancelDialog()}
                    onResolve={(content) => void save(() => session.resolve(content))}
                />
            )}
            {state.move && (
                <Modal
                    title="Документ изменился"
                    onClose={() => session.cancelDialog()}
                    closeDisabled={state.saving}
                    className="document-move-modal"
                >
                    <p>
                        {
                            {
                                boundary: 'Дизайн-система опубликована. Перенести ваши правки в новый черновик?',
                                missing: 'Документ удалён откатом. Создать его заново и перенести ваши правки?',
                                identity: 'Появился новый документ. Перенести ваши правки в этот файл?',
                            }[state.move.reason]
                        }
                    </p>
                    {state.error && <p role="alert">{state.error}</p>}
                    <footer>
                        <button disabled={state.saving} onClick={() => session.cancelDialog()}>
                            Остаться в редакторе
                        </button>
                        <button
                            className="primary"
                            disabled={state.saving}
                            onClick={() => void save(() => session.transfer())}
                        >
                            Перенести правки
                        </button>
                    </footer>
                </Modal>
            )}
        </div>
    );
}
