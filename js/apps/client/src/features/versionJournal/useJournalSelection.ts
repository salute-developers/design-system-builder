import { useCallback, useEffect, useState } from 'react';
import type { JournalRevertSelectionDto, JournalSource } from '../../api/journalActionContracts';

/** Предел явно отмеченных и исключённых действий одного запроса отмены. */
export const MAX_JOURNAL_SELECTION = 200;

type SelectionState =
    | { mode: 'ids'; keys: ReadonlySet<string> }
    | { mode: 'filter'; excluded: ReadonlySet<string> };

const empty: SelectionState = { mode: 'ids', keys: new Set() };

/**
 * Флажки списка журнала текущего фильтра. «Выбрать всё» выбирает все действия фильтра во всём снимке, включая
 * незагруженные страницы; снятые после этого флажки становятся исключениями. Смена фильтра или снимка очищает выбор.
 */
export const useJournalSelection = (filter: 'all' | JournalSource, snapshot: string | undefined) => {
    const [state, setState] = useState<SelectionState>(empty);
    const [limitReached, setLimitReached] = useState(false);
    useEffect(() => {
        setState(empty);
        setLimitReached(false);
    }, [filter, snapshot]);

    const isSelected = useCallback(
        (key: string) => (state.mode === 'ids' ? state.keys.has(key) : !state.excluded.has(key)),
        [state],
    );

    const toggle = useCallback(
        (key: string) => {
            const set = new Set(state.mode === 'ids' ? state.keys : state.excluded);
            if (set.has(key)) set.delete(key);
            else if (set.size >= MAX_JOURNAL_SELECTION) {
                setLimitReached(true);
                return;
            } else set.add(key);
            setLimitReached(false);
            setState(state.mode === 'ids' ? { mode: 'ids', keys: set } : { mode: 'filter', excluded: set });
        },
        [state],
    );

    const count = useCallback(
        (total: number) =>
            state.mode === 'ids' ? state.keys.size : Math.max(0, total - state.excluded.size),
        [state],
    );

    const allState = useCallback(
        (total: number): 'none' | 'some' | 'all' => {
            const selected = count(total);
            if (selected === 0) return 'none';
            if (state.mode === 'filter') return state.excluded.size === 0 ? 'all' : 'some';
            return selected >= total ? 'all' : 'some';
        },
        [count, state],
    );

    const toggleAll = useCallback(
        (total: number) => {
            setLimitReached(false);
            setState(allState(total) === 'all' ? empty : { mode: 'filter', excluded: new Set() });
        },
        [allState],
    );

    const clear = useCallback(() => {
        setLimitReached(false);
        setState(empty);
    }, []);

    const selection = useCallback(
        (total: number): JournalRevertSelectionDto | undefined => {
            if (count(total) === 0) return undefined;
            return state.mode === 'ids'
                ? { mode: 'ids', actionIds: [...state.keys] }
                : { mode: 'filter', source: filter === 'all' ? null : filter, excludedActionIds: [...state.excluded] };
        },
        [count, filter, state],
    );

    /** Флажок недоступен: явный выбор достиг предела и строка не отмечена. */
    const blocked = useCallback(
        (key: string) => state.mode === 'ids' && state.keys.size >= MAX_JOURNAL_SELECTION && !state.keys.has(key),
        [state],
    );

    // Явный выбор на пределе: остальные флажки недоступны, предел объясняет общее сообщение.
    const atLimit = state.mode === 'ids' && state.keys.size >= MAX_JOURNAL_SELECTION;
    return { isSelected, toggle, toggleAll, count, allState, clear, selection, blocked, limitReached: limitReached || atLimit };
};
