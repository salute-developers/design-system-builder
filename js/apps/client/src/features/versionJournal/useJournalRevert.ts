import type { DraftRefreshOptions } from '../../api/editorContracts';
import { useRef, useState } from 'react';
import type { DraftChangeDto, EditorContextKey } from '../../api/editorContracts';
import { waitForDraftAutosaveIdle } from '../../api/draftAutosaveActivity';
import { versionJournalRepository as repository } from '../../api/versionJournalRepository';
import type { JournalActionViewModel } from './journalPresenter';
import type { JournalSource } from '../../api/journalActionContracts';
import { errorCode } from './useJournal';

const revertErrors: Record<string, string> = {
    DRAFT_CHANGE_STALE: 'Черновик уже изменился. Журнал обновлён; выберите изменение ещё раз.',
    REVERT_DEPENDENCY_CONFLICT: 'Изменение нельзя отменить из-за зависимых изменений. Журнал обновлён.',
    JOURNAL_SNAPSHOT_STALE: 'Журнал изменился. Проверьте актуальные данные и повторите действие.',
    DRAFT_CHANGED: 'Черновик изменился. Проверьте актуальные данные и повторите действие.',
    GROUP_REVERT_REQUIRED: 'Изменение теперь входит в пакет. Выберите группу в обновлённом журнале.',
    JOURNAL_GROUP_STALE: 'Состав группы изменился. Проверьте актуальные данные.',
};
const revertError = (cause: unknown) =>
    revertErrors[errorCode(cause) ?? ''] ?? 'Не удалось полностью отменить изменение. Журнал обновлён.';

export const useJournalRevert = (
    context: EditorContextKey | undefined,
    onReload: () => Promise<void>,
    refreshChanges?: (changes: DraftChangeDto[], options?: DraftRefreshOptions) => Promise<void>,
) => {
    const reload = useRef(onReload);
    reload.current = onReload;
    const [operationError, setOperationError] = useState<string>();
    const [reverting, setReverting] = useState<string>();
    const [refreshFailed, setRefreshFailed] = useState(false);
    const pendingRefresh = useRef<Pick<JournalActionViewModel, 'key' | 'changes'>>();
    const [confirmation, setConfirmation] = useState<
        | { kind: 'group'; action: JournalActionViewModel }
        | { kind: 'draft'; draftId: string; revision: number }
        | {
              kind: 'source';
              draftId: string;
              revision: number;
              source: JournalSource;
              count: number;
              affectedSources: JournalSource[];
          }
    >();
    const pendingError = useRef<string>();
    const running = useRef(false);
    const unknownOutcome = useRef(false);
    const refresh = async (action: Pick<JournalActionViewModel, 'key' | 'changes'>) => {
        if (context) await waitForDraftAutosaveIdle(context, 10_000);
        // Снимок редактора может изменить курсор и запустить перезагрузку журнала.
        // Завершаем её до явного чтения журнала, чтобы запросы не отменяли друг друга.
        const results: PromiseSettledResult<void>[] = [];
        try {
            await refreshChanges?.(action.changes, unknownOutcome.current ? { outcome: 'unknown' } : undefined);
        } catch (reason) {
            results.push({ status: 'rejected' as const, reason });
        }
        results.push(...(await Promise.allSettled([reload.current()])));
        const failed = results.find((result): result is PromiseRejectedResult => result.status === 'rejected');
        if (failed) throw failed.reason;
        setRefreshFailed(false);
    };
    const refreshError = () => {
        setRefreshFailed(true);
        setOperationError(
            pendingError.current
                ? 'Не удалось полностью отменить изменение и обновить данные редактора. Повторите загрузку данных.'
                : 'Изменение отменено, но данные редактора не обновлены. Повторите загрузку данных.',
        );
    };
    const finishRefresh = async (action: Pick<JournalActionViewModel, 'key' | 'changes'>) => {
        try {
            await refresh(action);
            setOperationError(pendingError.current);
        } catch {
            refreshError();
        } finally {
            running.current = false;
            setReverting(undefined);
        }
    };
    const execute = async (action: JournalActionViewModel) => {
        if (!action.canRevert || running.current || refreshFailed) return;
        running.current = true;
        setReverting(action.key);
        setOperationError(undefined);
        pendingError.current = undefined;
        unknownOutcome.current = false;
        const attempted: DraftChangeDto[] = [];
        try {
            if (!context) throw new Error('Контекст журнала недоступен');
            await waitForDraftAutosaveIdle(context, 10_000);
            const server = action.serverAction;
            if (!server) throw new Error('Серверное действие журнала недоступно');
            if (server.item.grouped) {
                if (!server.context.draftId || !server.fingerprint) throw new Error('Группа недоступна для отмены');
                attempted.push(...action.changes);
                unknownOutcome.current = true;
                await repository.revertAction(context, action.key, server.context.draftId, server.fingerprint);
            } else {
                const details = await repository.actionDetails(context, action.key, server.snapshot);
                attempted.push(...details.items);
                const target = details.items[0];
                if (!target) throw new Error('Изменение недоступно для отмены');
                if (server.item.relatedSubject) {
                    const primary = details.items.find(
                        (item) => item.entityType === server.item.entityType && item.entityId === server.item.entityId,
                    );
                    const links = details.items.filter((item) => item !== primary);
                    if (!primary || !links.length) throw new Error('Связанное изменение недоступно для отмены');
                    await repository.revertChanges(
                        context,
                        primary.operation === 'created' ? [...links, primary] : [primary, ...links],
                    );
                } else await repository.revertChange(context, target, server.item.revertPaths ?? undefined);
            }
        } catch (cause) {
            pendingError.current = revertError(cause);
            unknownOutcome.current = attempted.length > 0;
        }
        pendingRefresh.current = { ...action, changes: attempted };
        await finishRefresh(pendingRefresh.current);
    };
    const revert = async (action: JournalActionViewModel) => {
        if (action.serverAction?.item.grouped) {
            if (!action.canRevert || running.current || refreshFailed || !context) return;
            if (action.serverAction.fingerprint) {
                setConfirmation({ kind: 'group', action });
                return;
            }
            running.current = true;
            setReverting(action.key);
            setOperationError(undefined);
            try {
                await waitForDraftAutosaveIdle(context, 10_000);
                const details = await repository.actionDetails(context, action.key, action.serverAction.snapshot);
                setConfirmation({
                    kind: 'group',
                    action: {
                        ...action,
                        changes: details.items,
                        serverAction: {
                            ...action.serverAction,
                            context: details.context,
                            fingerprint: details.fingerprint,
                        },
                    },
                });
            } catch (cause) {
                setOperationError(revertErrors[errorCode(cause) ?? ''] ??
                    'Не удалось загрузить группу. Изменение не отменено. Повторите попытку.');
                try {
                    await reload.current();
                } catch { /* Команда ещё не отправлялась: повтор чтения группы остаётся доступен. */ }
            } finally {
                running.current = false;
                setReverting(undefined);
            }
        } else await execute(action);
    };
    const resetDraft = async (draftId: string, revision: number, source?: JournalSource) => {
        if (!context || running.current || refreshFailed) return;
        running.current = true;
        setReverting('draft');
        setOperationError(undefined);
        pendingError.current = undefined;
        unknownOutcome.current = true;
        pendingRefresh.current = { key: 'draft', changes: [] };
        try {
            await waitForDraftAutosaveIdle(context, 10_000);
            await repository.revertDraft(context, draftId, revision, source);
        } catch (cause) {
            pendingError.current = revertError(cause);
        }
        await finishRefresh(pendingRefresh.current);
    };
    const confirm = async () => {
        const selected = confirmation;
        setConfirmation(undefined);
        if (!selected) return;
        if (selected.kind === 'group') await execute(selected.action);
        else
            await resetDraft(
                selected.draftId,
                selected.revision,
                selected.kind === 'source' ? selected.source : undefined,
            );
    };
    const retryRefresh = async () => {
        const action = pendingRefresh.current;
        if (!action || running.current) return;
        running.current = true;
        setReverting(action.key);
        await finishRefresh(action);
    };
    return {
        revert,
        reverting,
        operationError,
        refreshFailed,
        retryRefresh,
        confirmation,
        confirm,
        cancelConfirmation: () => setConfirmation(undefined),
        requestDraftReset: (draftId: string, revision: number) => setConfirmation({ kind: 'draft', draftId, revision }),
        requestSourceReset: (
            draftId: string,
            revision: number,
            source: JournalSource,
            count: number,
            affectedSources: JournalSource[],
        ) => {
            if (running.current || refreshFailed || !context) return;
            setConfirmation({ kind: 'source', draftId, revision, source, count, affectedSources });
        },
    };
};
