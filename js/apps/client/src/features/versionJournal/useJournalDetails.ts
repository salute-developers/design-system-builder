import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { versionJournalRepository as repository } from '../../api/versionJournalRepository';
import type { JournalActionDetailsDto } from '../../api/journalActionContracts';
import type { EditorContextKey } from '../../api/editorContracts';
import { presentJournal, type JournalActionViewModel, type JournalPresenterInput } from './journalPresenter';
import { tokenRepository } from '../../api/tokenRepository';
import { journalFieldCoordinates } from './journalFields';
import { journalFieldOrigin } from './journalOrigins';
import { isJournalColorField } from './journalColorGroups';
import { errorCode } from './useJournal';

/** Загружает подробности выбранного действия отдельно от списка. */
export function useJournalDetails(
    context: EditorContextKey | undefined,
    action: JournalActionViewModel | undefined,
    presentation: Omit<JournalPresenterInput, 'changes' | 'context'>,
    onReload: () => Promise<void>,
    snapshotState?: { stale: boolean; onStale: () => Promise<void>; version?: () => number },
) {
    const [state, setState] = useState<{
        key: string;
        details?: JournalActionDetailsDto;
        palette?: JournalPresenterInput['palette'];
        loading: boolean;
        error?: string;
        stale?: boolean;
    }>();
    const pending = useRef<AbortController>();
    const reload = useRef(onReload);
    reload.current = onReload;
    const sharedSnapshot = useRef(snapshotState);
    sharedSnapshot.current = snapshotState;
    const server = action?.serverAction;
    const key = server ? JSON.stringify([context, action.key, server.snapshot]) : '';
    const { tokens, components, actorLabels, componentMetadata, palette, readOnly } = presentation;
    const load = useCallback(
        async (cursor?: string, previous?: JournalActionDetailsDto) => {
            if (!context || !action || !server) return;
            pending.current?.abort();
            const controller = new AbortController();
            pending.current = controller;
            const notification = sharedSnapshot.current?.version?.();
            setState((current) =>
                current?.key === key ? { ...current, loading: true, error: undefined } : { key, loading: true },
            );
            try {
                const page = await repository.actionDetails(context, action.key, server.snapshot, {
                    cursor,
                    signal: controller.signal,
                });
                if (controller.signal.aborted) return;
                const details = { ...page, items: [...(previous?.items ?? []), ...page.items] };
                const needsPalette = details.items.some(
                    (change) => change.previousValue?.palette_id || change.currentValue?.palette_id,
                );
                const detailPalette =
                    needsPalette && !palette?.length
                        ? await tokenRepository.listPalette(context, controller.signal)
                        : palette;
                if (controller.signal.aborted) return;
                if (cursor && (sharedSnapshot.current?.stale || notification !== sharedSnapshot.current?.version?.())) {
                    setState((current) => current?.key === key ? { ...current, loading: false } : current);
                    return;
                }
                setState({ key, details, palette: detailPalette, loading: false });
            } catch (cause) {
                if (controller.signal.aborted) return;
                if (errorCode(cause) === 'JOURNAL_SNAPSHOT_STALE') {
                    void sharedSnapshot.current?.onStale();
                    setState((current) => ({
                        ...current, key, loading: false, stale: true,
                        error: 'Журнал изменился. Загруженные подробности сохранены. Обновите журнал для продолжения.',
                    }));
                } else
                    setState((current) => ({
                        ...current,
                        key,
                        loading: false,
                        error: 'Не удалось загрузить подробности. Обновите журнал.',
                    }));
            }
        },
        [key],
    );
    useEffect(() => {
        setState(undefined);
        void load();
        return () => pending.current?.abort();
    }, [load]);
    const current = state?.key === key ? state : undefined;
    const stale = Boolean(current?.stale || snapshotState?.stale);
    const value = useMemo(() => {
        const details = current?.details;
        if (!context || !action || !server || !details) return undefined;
        const members = presentJournal({
            changes: details.items,
            context,
            tokens,
            components,
            actorLabels,
            componentMetadata,
            palette: current.palette ?? palette,
            readOnly,
        }).map((member) => ({
            ...member,
            changedFields: member.changedFields.map((field) => ({
                ...field,
                ...journalFieldCoordinates(member.changes[0]),
            })),
        }));
        const single =
            members.find(
                (member) =>
                    member.changedFields.some((field) => field.path === server.item.path) ||
                    member.revertPaths?.some((path) => server.item.revertPaths?.includes(path)),
            ) ?? members[0];
        const multipleSourceTokens = new Set((server.item.origins ?? []).map((origin) => origin.tokenId)).size > 1;
        const wholeRecord = server.item.grouped || server.item.path === null;
        const value: JournalActionViewModel = wholeRecord
            ? {
                  ...action,
                  changes: details.items,
                  revertPaths: undefined,
                  changedFields: members.flatMap((member) =>
                      server.item.grouped
                          ? member.changedFields.map((field) => {
                                const origin = journalFieldOrigin(field, server.item.origins ?? [], tokens);
                                return {
                                    ...field,
                                    ...origin,
                                    label:
                                        isJournalColorField(field, tokens) ||
                                        (origin.role === 'direct' && !multipleSourceTokens)
                                            ? field.label
                                            : [member.title, field.label].filter(Boolean).join(' · '),
                                };
                            })
                          : member.changedFields,
                  ),
                  paletteSteps: members.some((member) => member.paletteSteps !== undefined)
                      ? members.flatMap((member) => member.paletteSteps ?? [])
                      : undefined,
                  serverAction: { ...server, fingerprint: details.fingerprint },
              }
            : {
                  ...action,
                  ...single,
                  key: action.key,
                  serverAction: { ...server, fingerprint: details.fingerprint },
              };
        return value;
    }, [
        current?.details,
        current?.palette,
        key,
        tokens,
        components,
        actorLabels,
        componentMetadata,
        palette,
        readOnly,
    ]);
    return {
        action: server ? value : action,
        loading: Boolean(server && (!current || current.loading)),
        error: current?.error,
        hasMore: Boolean(current?.details?.nextCursor && !stale),
        refresh: () => stale ? reload.current() : load(current?.details?.nextCursor ?? undefined, current?.details),
        loadMore: () => stale || current?.loading || !current?.details?.nextCursor
            ? Promise.resolve()
            : load(current.details.nextCursor, current.details),
    };
}
