import type { DraftRefreshOptions } from '../../api/editorContracts';
import { useRef, useState } from 'react';
import type { DraftTokenTarget, DraftRefreshChange, EditorContextKey } from '../../api/editorContracts';
import { waitForDraftAutosaveIdle } from '../../api/draftAutosaveActivity';
import { versionJournalRepository as repository } from '../../api/versionJournalRepository';

/** Сброс невозможен без потери данных: текст ошибки показывается пользователю как есть. */
export class TokenResetError extends Error {
    readonly actionId?: string;
    constructor(message: string, actionId?: string) {
        super(message);
        this.actionId = actionId;
    }
}

const CREATED_IN_DRAFT = 'Токен создан в этом черновике: отменить его можно только удалением токена.';
const RESET_FAILED = 'Не удалось сбросить изменения токена.';
const RESET_UNCONFIRMED =
    'Не удалось подтвердить полный сброс токена. Изменения могли отмениться частично. Проверьте актуальные значения.';
const REFRESH_FAILED = 'Не удалось обновить данные после сброса. Повторите загрузку данных.';

/** Предел записей одного пакетного отката на сервере. */
const REVERT_BATCH_LIMIT = 200;

/**
 * Откатывает изменения токенов [tokenIds] в черновике темы пакетным откатом журнала: от новой записи к старой, одним
 * запросом и одной транзакцией для каждой группы. Возвращает число отменённых записей. Больше
 * [REVERT_BATCH_LIMIT] записей уходит несколькими пакетами, атомарен каждый пакет. Токен, созданный в черновике,
 * не откатывается: откат его записи удалил бы токен во всех темах. Сбой следующей команды может оставить сброс
 * частичным; вызывающий код перечитывает состояние всех попыток, включая команду с потерянным ответом.
 */
export const resetTokenChanges = async (
    context: EditorContextKey,
    tokenIds: ReadonlySet<string>,
    onAttempt?: (changes: DraftTokenTarget[]) => void,
    draftId?: string,
) => {
    if (!tokenIds.size) return 0;
    await waitForDraftAutosaveIdle(context, 10_000);
    const selected = await repository.listTokenTargets(context, tokenIds, draftId);
    const changes = selected.targets;
    const grouped = changes.find((change) => change.actionId && !change.actionFingerprint);
    if (grouped?.actionId) throw new TokenResetError(
        'Изменение входит в пакет. Откройте журнал, чтобы отменить всю группу.', grouped.actionId,
    );
    if (changes.some((change) => change.entityType === 'token' && change.operation === 'created'))
        throw new TokenResetError(CREATED_IN_DRAFT);
    const groups = new Map<string, DraftTokenTarget[]>();
    for (const change of changes) {
        if (!change.actionId) continue;
        const members = groups.get(change.actionId) ?? [];
        members.push(change);
        groups.set(change.actionId, members);
    }
    for (const [actionId, members] of groups) {
        if (new Set(members.map((member) => member.actionFingerprint)).size !== 1)
            throw new TokenResetError('Состав группы изменился. Обновите журнал.', actionId);
    }
    for (const [actionId, members] of groups) {
        onAttempt?.(members);
        await repository.revertAction(context, actionId, selected.draftId, members[0].actionFingerprint!);
    }
    const singles = changes.filter((change) => !change.actionId);
    for (let start = 0; start < singles.length; start += REVERT_BATCH_LIMIT) {
        const batch = singles.slice(start, start + REVERT_BATCH_LIMIT);
        // Потерянный ответ не доказывает отсутствие COMMIT: обновляем и неизвестный результат попытки.
        onAttempt?.(batch);
        await repository.revertAddressed(context, selected.draftId, batch);
    }
    return changes.length;
};

/** Сброс изменений токена из инспектора: после отката экран перечитывает данные через [onDone]. */
export const useTokenReset = (
    context: EditorContextKey | undefined,
    onDone: (changes: DraftRefreshChange[], options?: DraftRefreshOptions) => Promise<void> | void,
    draftId?: string,
    onDiscoveryFailure?: () => Promise<void> | void,
) => {
    const [busy, setBusy] = useState(false);
    const running = useRef(false);
    const [error, setError] = useState<string | null>(null);
    const [groupActionId, setGroupActionId] = useState<string>();
    const [refreshFailed, setRefreshFailed] = useState(false);
    const pendingRead = useRef<() => Promise<void>>();
    const operationError = useRef<string | null>(null);
    const retryRefresh = async () => {
        if (running.current || !pendingRead.current) return;
        running.current = true;
        setBusy(true);
        try {
            await pendingRead.current();
            pendingRead.current = undefined;
            setRefreshFailed(false);
            setError(operationError.current);
        } catch {
            setError([operationError.current, REFRESH_FAILED].filter(Boolean).join(' '));
        } finally {
            running.current = false;
            setBusy(false);
        }
    };
    const reset = async (tokenIds: ReadonlySet<string>) => {
        if (!context || context.versionId || running.current) return;
        if (pendingRead.current) {
            setError([operationError.current, 'Сначала повторите загрузку данных после предыдущего сброса.'].filter(Boolean).join(' '));
            return;
        }
        running.current = true;
        setBusy(true);
        setError(null);
        setGroupActionId(undefined);
        operationError.current = null;
        const attempted: DraftTokenTarget[] = [];
        let discoveryFailed = false;
        let unknownOutcome = false;
        try {
            await resetTokenChanges(context, tokenIds, (batch) => attempted.push(...batch), draftId);
        } catch (cause) {
            unknownOutcome = attempted.length > 0;
            discoveryFailed = !attempted.length && !(cause instanceof TokenResetError);
            const failure = unknownOutcome ? RESET_UNCONFIRMED : RESET_FAILED;
            operationError.current = cause instanceof TokenResetError ? cause.message : failure;
            if (cause instanceof TokenResetError) setGroupActionId(cause.actionId);
            setError(operationError.current);
        } finally {
            pendingRead.current = async () => {
                if (discoveryFailed && onDiscoveryFailure) await onDiscoveryFailure();
                else if (unknownOutcome) await onDone(attempted, { outcome: 'unknown' });
                else await onDone(attempted);
            };
            try {
                await pendingRead.current();
                pendingRead.current = undefined;
                setRefreshFailed(false);
            } catch {
                setRefreshFailed(true);
                setError([operationError.current, REFRESH_FAILED].filter(Boolean).join(' '));
            } finally {
                running.current = false;
                setBusy(false);
            }
        }
    };
    return { reset, busy, error, refreshFailed, retryRefresh, groupActionId };
};
