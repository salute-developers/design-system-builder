import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { isAxiosError } from 'axios';
import type { Meta } from '../../controllers/componentBuilder/type';
import type { DraftChangeDto, EditorContextKey, PaletteDto, TokenDefinitionDto } from '../../api/editorContracts';
import { versionJournalRepository as repository } from '../../api/versionJournalRepository';
import { tokenRepository } from '../../api/tokenRepository';
import type { AutosaveStatus } from '../../api/tokenAutosaveQueue';
import { presentJournal, isComponentJournalChange } from './journalPresenter';
import { loadJournalComponentMetadata, type JournalComponentMetadata } from '../../api/journalComponentMetadata';
import type { JournalActionPageDto, JournalActionDto, JournalSource } from '../../api/journalActionContracts';
import { journalOriginSummary } from './journalOrigins';
import { journalParameterLabel, type JournalValue } from './journalFields';

interface JournalData {
    actionPage?: JournalActionPageDto;
    changes: DraftChangeDto[];
    total?: number;
    readAt?: number;
    tokens: TokenDefinitionDto[];
    tokensReadAt?: number;
    actorLabels: Record<string, string>;
    componentMetadata?: JournalComponentMetadata;
    palette: PaletteDto[];
}

const emptyJournal: JournalData = { changes: [], tokens: [], actorLabels: {}, palette: [] };
const previewState = (item: JournalActionDto, side: 'before' | 'after') => {
    if (!item.preview || item.preview.label) return item.subject;
    const segments = item.preview.path.slice(1).split('/');
    let value: unknown = item.preview[side];
    for (const segment of [...segments].reverse()) {
        if (/^\d+$/.test(segment)) {
            const array: unknown[] = [];
            array[Number(segment)] = value;
            value = array;
        } else value = { [segment]: value };
    }
    return { ...item.subject, ...(value as Record<string, unknown>) };
};
const actionChange = (item: JournalActionDto, page: JournalActionPageDto): DraftChangeDto => ({
    changeId: item.actionId,
    versionId: page.context.draftId ?? page.context.versionId ?? '',
    entityType: item.entityType,
    entityId: item.entityId,
    operation: item.operation,
    changedPaths: item.path ? [item.path] : item.preview ? [item.preview.path] : [],
    previousValue: item.operation === 'created' ? null : previewState(item, 'before'),
    currentValue: item.operation === 'deleted' ? null : previewState(item, 'after'),
    actorId: item.actorId,
    changedAt: item.changedAt,
    editRevision: 0,
    parameterRevertSupported: true,
});
const actionChanges = (item: JournalActionDto, page: JournalActionPageDto) => {
    const changes = [actionChange(item, page)];
    if (item.relatedSubject)
        changes.push(
            actionChange(
                {
                    ...item,
                    ...item.relatedSubject,
                    actionId: item.relatedSubject.entityId,
                    preview: undefined,
                    relatedSubject: undefined,
                },
                page,
            ),
        );
    return changes;
};
export const errorCode = (error: unknown) => {
    let result: string | undefined;
    if (isAxiosError(error)) {
        const data: unknown = error.response?.data;
        if (data && typeof data === 'object') {
            const body = data as { code?: unknown; error?: unknown };
            const candidate = body.code ?? body.error;
            if (typeof candidate === 'string') {
                result = candidate;
            }
        }
    }
    return result;
};

const definitionCursor = (changes: DraftChangeDto[]) =>
    JSON.stringify(
        changes
            .filter((change) => change.entityType === 'token')
            .map((change) => [change.entityId, change.editRevision, change.changedAt])
            .sort(),
    );

const loadJournal = async (
    context: EditorContextKey,
    signal?: AbortSignal,
    previous?: JournalData,
    source?: JournalSource,
    cursor?: string,
): Promise<JournalData> => {
    const [actionPage, actorLabels] = await Promise.all([
        repository.listActions(context, { source, cursor, signal }),
        repository.listProjectActorLabels(context.projectId, signal),
    ]);
    const changes = actionPage.items.flatMap((item) => actionChanges(item, actionPage));
    const total = actionPage.summary?.total;
    // Изменение значения не меняет имена/типы. Отмена определения или новая его редакция меняет cursor.
    const reuseDefinitions =
        previous?.tokensReadAt !== undefined &&
        Date.now() - previous.tokensReadAt < 30_000 &&
        definitionCursor(previous.changes) === definitionCursor(changes);
    const tokens = reuseDefinitions ? previous.tokens : await tokenRepository.listDefinitions(context, signal);
    const tokensReadAt = reuseDefinitions ? previous.tokensReadAt : Date.now();
    const componentMetadata = changes.some(isComponentJournalChange)
        ? await loadJournalComponentMetadata(context, signal)
        : undefined;
    // Палитра нужна только значениям, записанным ссылкой `palette_id`.
    const palette = changes.some((change) => change.previousValue?.palette_id || change.currentValue?.palette_id)
        ? await tokenRepository.listPalette(context, signal)
        : [];
    return {
        actionPage,
        changes,
        total,
        readAt: Date.now(),
        tokens,
        tokensReadAt,
        actorLabels,
        componentMetadata,
        palette,
    };
};

export const useJournal = (
    context: EditorContextKey | undefined,
    components: Meta[],
    refreshKey: unknown,
    readOnly = false,
    enabled = true,
) => {
    const [source, setSource] = useState<JournalSource>();
    const [loadingMore, setLoadingMore] = useState(false);
    const [pageError, setPageError] = useState<string>();
    const [staleKey, setStaleKey] = useState<string>();
    const resourceKey = context
        ? [
              context.projectId,
              context.designSystemId,
              context.tenantId,
              context.versionId ?? 'draft',
          ].join(':')
        : '';
    const contextKey = `${resourceKey}:${source ?? 'all'}`;
    const [snapshot, setSnapshot] = useState<{ key: string; data: JournalData }>();
    const [status, setStatus] = useState<{ key: string; pending: boolean; error?: string }>();
    const request = useRef<{ generation: number; controller: AbortController }>();
    const generation = useRef(0);
    const notifications = useRef(new Map<string, number>());
    const changeVersion = useCallback(() => notifications.current.get(resourceKey) ?? 0, [resourceKey]);
    const confirmed = useRef<{ key: string; data: JournalData }>();
    const activeReload = useRef<{ key: string; resourceKey: string; generation: number; promise: Promise<void> }>();
    const reloadData = useCallback(
        (propagateFailure: boolean): Promise<void> => {
            if (!enabled) return Promise.resolve();
            // Смена курсора редактора и явное обновление после отмены используют одно чтение.
            const pending = activeReload.current;
            if (!propagateFailure && pending?.key === contextKey && !request.current?.controller.signal.aborted) {
                return pending.promise.catch(() => undefined);
            }
            const currentGeneration = ++generation.current;
            const notification = notifications.current.get(resourceKey);
            const promise: Promise<void> = (async () => {
                request.current?.controller.abort();
                const controller = new AbortController();
                request.current = { generation: currentGeneration, controller };
                setLoadingMore(false);
                setPageError(undefined);
                if (!context) {
                    setSnapshot(undefined);
                    setStatus({ key: contextKey, pending: false });
                    return;
                }
                setStatus({ key: contextKey, pending: true });
                try {
                    const loaded = await loadJournal(
                        context,
                        controller.signal,
                        confirmed.current?.key === contextKey ? confirmed.current.data : undefined,
                        source,
                    );
                    if (!controller.signal.aborted && request.current?.generation === currentGeneration) {
                        confirmed.current = { key: contextKey, data: loaded };
                        setSnapshot(confirmed.current);
                        setStaleKey(notifications.current.get(resourceKey) === notification ? undefined : contextKey);
                        setStatus({ key: contextKey, pending: false });
                    }
                } catch (cause) {
                    if (controller.signal.aborted) {
                        const replacement = activeReload.current;
                        // Смена фильтра заменяет чтение того же журнала. Другой контекст
                        // не подтверждает обновление исходной дизайн-системы/версии.
                        if (replacement?.resourceKey === resourceKey && replacement.generation !== currentGeneration) {
                            await replacement.promise;
                            return;
                        }
                    }
                    if (!controller.signal.aborted && request.current?.generation === currentGeneration) {
                        setStatus({
                            key: contextKey,
                            pending: false,
                            error:
                                errorCode(cause) === 'JOURNAL_LIMIT_EXCEEDED'
                                    ? 'Журнал слишком велик для загрузки целиком'
                                    : 'Не удалось загрузить журнал',
                        });
                    }
                    throw cause;
                }
            })();
            activeReload.current = { key: contextKey, resourceKey, generation: currentGeneration, promise };
            void promise
                .finally(() => {
                    if (activeReload.current?.promise === promise) activeReload.current = undefined;
                })
                .catch(() => undefined);
            return propagateFailure ? promise : promise.catch(() => undefined);
        },
        [contextKey, resourceKey, enabled, source],
    );
    const reload = useCallback(() => reloadData(false), [reloadData]);
    const reloadChecked = useCallback(() => reloadData(true), [reloadData]);
    const notifyChanged = useCallback(async () => {
        if (enabled) notifications.current.set(resourceKey, (notifications.current.get(resourceKey) ?? 0) + 1);
        if (enabled && confirmed.current?.key === contextKey) setStaleKey(contextKey);
        else await reloadData(false);
    }, [contextKey, resourceKey, enabled, reloadData]);
    useEffect(() => () => request.current?.controller.abort(), [contextKey, enabled]);
    useEffect(() => {
        void reload();
    }, [reload]);
    const previousRefresh = useRef({ contextKey, refreshKey });
    useEffect(() => {
        const previous = previousRefresh.current;
        previousRefresh.current = { contextKey, refreshKey };
        if (previous.contextKey === contextKey && previous.refreshKey !== refreshKey &&
            enabled) void notifyChanged();
    }, [contextKey, refreshKey, enabled, notifyChanged]);
    const hasSnapshot = snapshot?.key === contextKey;
    const data = hasSnapshot && snapshot ? snapshot.data : emptyJournal;
    const currentStatus = status?.key === contextKey ? status : undefined;
    const loading = Boolean(context && !hasSnapshot && (!currentStatus || currentStatus.pending));
    const error = currentStatus?.error;
    const presentItem = useCallback(
        (item: JournalActionDto, page: JournalActionPageDto) => {
            if (!context) throw new Error('Контекст журнала недоступен');
            const changes = actionChanges(item, page);
            const action = presentJournal({
                ...data,
                changes,
                components,
                context,
                readOnly,
                grouped: item.grouped,
            })[0];
            const origin = journalOriginSummary(item.origins ?? [], data.tokens);
            return {
                ...action,
                title: origin?.title ?? action.title,
                originDescriptions: origin?.descriptions,
                key: item.actionId,
                revertPaths: item.revertPaths?.length ? item.revertPaths : undefined,
                changedFields: item.preview?.label
                    ? [
                          {
                              path: item.preview.path,
                              label: journalParameterLabel(item.preview.label, item.subject.mode),
                              before: item.preview.before as JournalValue,
                              after: item.preview.after as JournalValue,
                              revertPaths: item.revertPaths ?? undefined,
                          },
                      ]
                    : action.changedFields,
                source: item.sources[0],
                platformLabel: item.grouped
                    ? [origin?.platforms && `Источник: ${origin.platforms}`, 'Пакет'].filter(Boolean).join(' · ')
                    : action.platformLabel,
                serverAction: { item, snapshot: page.snapshot, context: page.context },
            };
        },
        [components, context, data, readOnly],
    );
    const actions = useMemo(
        () => (context && data.actionPage ? data.actionPage.items.map((item) => presentItem(item, data.actionPage!)) : []),
        [context, data.actionPage, presentItem],
    );
    /** Строки журнала для действий вне загруженных страниц, например связанных действий расчёта отмены. */
    const presentActions = useCallback(
        (items: JournalActionDto[]) =>
            context && data.actionPage ? items.map((item) => presentItem(item, { ...data.actionPage!, items })) : [],
        [context, data.actionPage, presentItem],
    );
    const loadMore = useCallback(async () => {
        const previous = confirmed.current;
        if (
            !context ||
            loadingMore ||
            staleKey === contextKey ||
            activeReload.current?.key === contextKey ||
            previous?.key !== contextKey ||
            !previous.data.actionPage?.nextCursor
        )
            return;
        const controller = new AbortController();
        request.current?.controller.abort();
        const currentGeneration = ++generation.current;
        request.current = { generation: currentGeneration, controller };
        const notification = changeVersion();
        setLoadingMore(true);
        setPageError(undefined);
        try {
            const loaded = await loadJournal(
                context,
                controller.signal,
                previous.data,
                source,
                previous.data.actionPage.nextCursor,
            );
            if (controller.signal.aborted || generation.current !== currentGeneration ||
                notification !== changeVersion() || !loaded.actionPage) return;
            const merged: JournalData = {
                ...loaded,
                componentMetadata: loaded.componentMetadata ?? previous.data.componentMetadata,
                total: previous.data.total,
                changes: [...previous.data.changes, ...loaded.changes],
                actionPage: {
                    ...loaded.actionPage,
                    items: [...previous.data.actionPage.items, ...loaded.actionPage.items],
                    summary: previous.data.actionPage.summary,
                },
            };
            confirmed.current = { key: contextKey, data: merged };
            setSnapshot(confirmed.current);
        } catch (cause) {
            if (controller.signal.aborted || generation.current !== currentGeneration) return;
            if (errorCode(cause) === 'JOURNAL_SNAPSHOT_STALE') void notifyChanged();
            else setPageError('Не удалось загрузить следующую страницу');
        } finally {
            if (generation.current === currentGeneration) setLoadingMore(false);
        }
    }, [contextKey, loadingMore, source, staleKey, changeVersion, notifyChanged]);
    return {
        ...data,
        actions,
        presentActions,
        loading,
        error,
        reload,
        reloadChecked,
        notifyChanged,
        changeVersion,
        source,
        setSource,
        loadMore,
        loadingMore,
        pageError,
        stale: staleKey === contextKey,
    };
};

export const useReloadAfterAutosave = (status: AutosaveStatus | undefined, reload: () => Promise<void>) => {
    const previous = useRef(status);
    useEffect(() => {
        if (previous.current && previous.current !== 'saved' && status === 'saved') void reload();
        previous.current = status;
    }, [reload, status]);
};
