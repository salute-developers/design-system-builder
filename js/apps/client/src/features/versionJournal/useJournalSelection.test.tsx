import { act, renderHook } from '@testing-library/react';
import { expect, it } from 'vitest';
import { MAX_JOURNAL_SELECTION, useJournalSelection } from './useJournalSelection';

it('отмечает отдельные строки и передаёт их явным выбором', () => {
    const { result } = renderHook(() => useJournalSelection('colors', 'draft/1'));
    act(() => result.current.toggle('a'));
    act(() => result.current.toggle('b'));
    expect(result.current.count(10)).toBe(2);
    expect(result.current.allState(10)).toBe('some');
    expect(result.current.selection(10)).toEqual({ mode: 'ids', actionIds: ['a', 'b'] });
    act(() => result.current.toggle('a'));
    expect(result.current.isSelected('a')).toBe(false);
    expect(result.current.count(10)).toBe(1);
});

it('«Выбрать всё» охватывает весь фильтр, а снятые флажки становятся исключениями', () => {
    const { result } = renderHook(() => useJournalSelection('colors', 'draft/1'));
    act(() => result.current.toggleAll(41));
    expect(result.current.allState(41)).toBe('all');
    expect(result.current.count(41)).toBe(41);
    expect(result.current.isSelected('не загружена')).toBe(true);
    act(() => result.current.toggle('x'));
    expect(result.current.allState(41)).toBe('some');
    expect(result.current.count(41)).toBe(40);
    expect(result.current.selection(41)).toEqual({ mode: 'filter', source: 'colors', excludedActionIds: ['x'] });
    act(() => result.current.toggleAll(41));
    expect(result.current.allState(41)).toBe('all');
    act(() => result.current.toggleAll(41));
    expect(result.current.allState(41)).toBe('none');
    expect(result.current.selection(41)).toBeUndefined();
});

it('все изменения передаются без раздела', () => {
    const { result } = renderHook(() => useJournalSelection('all', 'draft/1'));
    act(() => result.current.toggleAll(3));
    expect(result.current.selection(3)).toEqual({ mode: 'filter', source: null, excludedActionIds: [] });
});

it('не даёт отметить и исключить больше предела', () => {
    const { result } = renderHook(() => useJournalSelection('all', 'draft/1'));
    for (let index = 0; index < MAX_JOURNAL_SELECTION; index++) act(() => result.current.toggle(`a${index}`));
    expect(result.current.blocked('extra')).toBe(true);
    expect(result.current.blocked('a0')).toBe(false);
    act(() => result.current.toggle('extra'));
    expect(result.current.count(500)).toBe(MAX_JOURNAL_SELECTION);
    expect(result.current.limitReached).toBe(true);

    act(() => result.current.toggleAll(500));
    for (let index = 0; index < MAX_JOURNAL_SELECTION; index++) act(() => result.current.toggle(`x${index}`));
    act(() => result.current.toggle('x-extra'));
    expect(result.current.count(500)).toBe(500 - MAX_JOURNAL_SELECTION);
    expect(result.current.limitReached).toBe(true);
});

it('смена фильтра или снимка очищает выбор', () => {
    const { result, rerender } = renderHook(({ filter, snapshot }) => useJournalSelection(filter, snapshot), {
        initialProps: { filter: 'colors' as const, snapshot: 'draft/1' },
    });
    act(() => result.current.toggle('a'));
    rerender({ filter: 'colors', snapshot: 'draft/2' });
    expect(result.current.count(5)).toBe(0);
    act(() => result.current.toggleAll(5));
    rerender({ filter: 'sizes' as never, snapshot: 'draft/2' });
    expect(result.current.allState(5)).toBe('none');
});
