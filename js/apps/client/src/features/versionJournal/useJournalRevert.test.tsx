import { act, renderHook } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import type { DraftChangeDto } from '../../api/editorContracts';
import type { JournalActionViewModel } from './journalPresenter';

const operations = vi.hoisted(() => ({
    revertChange: vi.fn(), revertChanges: vi.fn(), revertAction: vi.fn(), actionDetails: vi.fn(),
    waitForDraftAutosaveIdle: vi.fn(), revertDraft: vi.fn(),
    planSelectionRevert: vi.fn(), revertSelection: vi.fn(),
}));
vi.mock('../../api/versionJournalRepository', () => ({ versionJournalRepository: operations }));
vi.mock('../../api/draftAutosaveActivity', () => operations);

import { presentJournal } from './journalPresenter';
import { useJournalRevert } from './useJournalRevert';

const context = { projectId: 'project', designSystemId: 'system', tenantId: 'tenant' };
const changes = [1, 2, 3].map(
    (id) => ({ changeId: String(id), entityType: 'token-value', entityId: String(id) }) as DraftChangeDto,
);
const action = {
    key: 'g_combined', canRevert: true, changes,
    serverAction: {
        item: { actionId: 'g_combined', grouped: true },
        context: { draftId: 'draft' }, snapshot: 'draft/7', fingerprint: 'combined/1',
    },
} as JournalActionViewModel;
const confirmRevert = async (result: { current: ReturnType<typeof useJournalRevert> }, selected = action) => {
    await act(() => result.current.revert(selected));
    await act(() => result.current.confirm());
};

beforeEach(() => {
    operations.revertChange.mockReset().mockResolvedValue({});
    operations.revertChanges.mockReset().mockResolvedValue({});
    operations.revertAction.mockReset().mockResolvedValue({});
    operations.revertDraft.mockReset().mockResolvedValue({});
    operations.actionDetails.mockReset();
    operations.planSelectionRevert.mockReset();
    operations.revertSelection.mockReset().mockResolvedValue({});
    operations.waitForDraftAutosaveIdle.mockReset().mockResolvedValue(undefined);
});

it('подтверждает весь раздел одним запросом и обновляет редактор до чтения журнала', async () => {
    const order: string[] = [];
    const refresh = vi.fn(async () => { order.push('editor'); });
    const reload = vi.fn(async () => { order.push('journal'); });
    const { result } = renderHook(() => useJournalRevert(context, reload, refresh));
    act(() => result.current.requestSourceReset('draft', 7, 'colors', 41, ['colors', 'palette']));
    expect(result.current.confirmation).toMatchObject({ kind: 'source', count: 41, affectedSources: ['colors', 'palette'] });
    expect(operations.revertDraft).not.toHaveBeenCalled();
    await act(() => result.current.confirm());
    expect(operations.revertDraft).toHaveBeenCalledExactlyOnceWith(context, 'draft', 7, 'colors');
    expect(operations.revertAction).not.toHaveBeenCalled();
    expect(refresh).toHaveBeenCalledWith([], { outcome: 'unknown' });
    expect(order).toEqual(['editor', 'journal']);
});

it('отмена подтверждения не отправляет команду, конфликт редакции не повторяет запись', async () => {
    const reload = vi.fn().mockResolvedValue(undefined);
    const { result } = renderHook(() => useJournalRevert(context, reload));
    act(() => result.current.requestSourceReset('draft', 7, 'colors', 2, ['colors']));
    act(() => result.current.cancelConfirmation());
    expect(operations.revertDraft).not.toHaveBeenCalled();
    operations.revertDraft.mockRejectedValueOnce({ isAxiosError: true, response: { data: { code: 'DRAFT_CHANGED' } } });
    act(() => result.current.requestSourceReset('draft', 7, 'colors', 2, ['colors']));
    await act(() => result.current.confirm());
    expect(operations.revertDraft).toHaveBeenCalledTimes(1);
    expect(reload).toHaveBeenCalledTimes(1);
    expect(result.current.operationError).toContain('Черновик изменился');
});

it('отправляет единую команду для группы больше 200 участников и сверяет неизвестный результат', async () => {
    const many = Array.from({ length: 401 }, (_, i) => ({ ...changes[0], entityId: String(i) }));
    operations.revertAction.mockRejectedValueOnce(new Error('response lost'));
    const reload = vi.fn().mockResolvedValue(undefined);
    const refresh = vi.fn().mockResolvedValue(undefined);
    const { result } = renderHook(() => useJournalRevert(context, reload, refresh));
    await confirmRevert(result, { ...action, changes: many });
    expect(operations.revertAction).toHaveBeenCalledExactlyOnceWith(context, 'g_combined', 'draft', 'combined/1');
    expect(operations.revertChanges).not.toHaveBeenCalled();
    expect(refresh).toHaveBeenCalledWith(many, { outcome: 'unknown' });
    expect(reload).toHaveBeenCalledTimes(1);
    expect(result.current.operationError).toContain('Не удалось полностью отменить');
});

it('после сбоя сверки повторяет только чтения без повторной отмены группы', async () => {
    operations.revertAction.mockRejectedValueOnce(new Error('offline'));
    const refresh = vi.fn().mockRejectedValueOnce(new Error('refresh failed')).mockResolvedValue(undefined);
    const { result } = renderHook(() => useJournalRevert(context, vi.fn().mockResolvedValue(undefined), refresh));
    await confirmRevert(result);
    expect(result.current.refreshFailed).toBe(true);
    await act(() => result.current.revert(action));
    expect(operations.revertAction).toHaveBeenCalledTimes(1);
    await act(() => result.current.retryRefresh());
    expect(operations.revertAction).toHaveBeenCalledTimes(1);
    expect(refresh).toHaveBeenLastCalledWith(changes, { outcome: 'unknown' });
    expect(result.current.refreshFailed).toBe(false);
    expect(result.current.operationError).toContain('Не удалось полностью отменить');
});

it('после offline до подтверждения позволяет повторить чтение группы без отправки отмены', async () => {
    operations.actionDetails.mockRejectedValueOnce(new Error('offline')).mockResolvedValue({
        items: changes, context: { draftId: 'draft' }, fingerprint: 'combined/1',
    });
    const reload = vi.fn().mockRejectedValueOnce(new Error('offline')).mockResolvedValue(undefined);
    const selected = { ...action, serverAction: { ...action.serverAction!, fingerprint: undefined } };
    const { result } = renderHook(() => useJournalRevert(context, reload));
    await act(() => result.current.revert(selected));
    expect(result.current.operationError).toContain('Изменение не отменено');
    expect(result.current.refreshFailed).toBe(false);
    expect(result.current.reverting).toBeUndefined();
    await act(() => result.current.revert(selected));
    expect(result.current.confirmation?.kind).toBe('group');
    expect(result.current.operationError).toBeUndefined();
    expect(operations.revertAction).not.toHaveBeenCalled();
    expect(operations.revertChanges).not.toHaveBeenCalled();
});

it('не снимает блокировку при раннем отказе одного чтения, пока второе ещё выполняется', async () => {
    let complete!: () => void;
    const reload = vi.fn().mockImplementation(() => new Promise<void>((resolve) => { complete = resolve; }));
    const refresh = vi.fn().mockRejectedValue(new Error('offline'));
    const { result } = renderHook(() => useJournalRevert(context, reload, refresh));
    await act(() => result.current.revert(action));
    let pending!: Promise<void>;
    await act(async () => { pending = result.current.confirm(); await Promise.resolve(); });
    expect(result.current.reverting).toBe(action.key);
    await act(() => result.current.revert(action));
    expect(operations.revertAction).toHaveBeenCalledTimes(1);
    await act(async () => { complete(); await pending; });
    expect(result.current.refreshFailed).toBe(true);
});

it('связанная пара стиля и подключения отменяется только серверной командой всей группы', async () => {
    const record = (entityType: string, entityId: string, currentValue: Record<string, unknown>) => ({
        changeId: entityId, versionId: 'draft', entityType, entityId, operation: 'created',
        changedPaths: Object.keys(currentValue).map((key) => `/${key}`), previousValue: null, currentValue,
        actorId: 'user', changedAt: '2026-11-06T07:03:58Z', editRevision: 1,
    }) as DraftChangeDto;
    const [row] = presentJournal({
        changes: [
            record('style', 'style-xxxs', { name: 'xxxs', variation_id: 'size' }),
            record('appearance-variation-value', 'link', { style_id: 'style-xxxs', position: 6 }),
        ],
        tokens: [], components: [], actorLabels: {}, context,
    });
    const grouped = { ...row, key: action.key, serverAction: action.serverAction };
    const { result } = renderHook(() => useJournalRevert(context, vi.fn().mockResolvedValue(undefined)));
    await confirmRevert(result, grouped);
    expect(operations.revertAction).toHaveBeenCalledExactlyOnceWith(context, 'g_combined', 'draft', 'combined/1');
    expect(operations.revertChanges).not.toHaveBeenCalled();
    expect(operations.revertChange).not.toHaveBeenCalled();
});

it.each(['created', 'deleted'] as const)('legacy %s style pair uses one atomic addressed command', async (operation) => {
    const primary = { ...changes[0], entityType: 'style', entityId: 'style', versionId: 'draft', operation };
    const link = { ...changes[1], entityType: 'appearance-variation-value', entityId: 'link', versionId: 'draft', operation };
    operations.actionDetails.mockResolvedValue({ items: [link, primary] });
    const legacy = { ...action, key: 's_style', serverAction: { ...action.serverAction!, item: {
        ...action.serverAction!.item, grouped: false, entityType: 'style', entityId: 'style',
        relatedSubject: { entityType: 'appearance-variation-value', entityId: 'link', subject: {} },
    } } };
    const { result } = renderHook(() => useJournalRevert(context, vi.fn().mockResolvedValue(undefined)));
    await act(() => result.current.revert(legacy));
    expect(operations.revertChanges).toHaveBeenCalledExactlyOnceWith(context,
        operation === 'created' ? [link, primary] : [primary, link]);
    expect(operations.revertChange).not.toHaveBeenCalled();
    expect(operations.revertAction).not.toHaveBeenCalled();
});

const selection = { mode: 'ids' as const, actionIds: ['a', 'b'] };
const plan = {
    draftRevision: 8, fingerprint: 'print', selectedCount: 2, related: [], affectedSources: ['colors'],
    blockedReason: null,
};

it('ждёт автосохранения до расчёта и отправляет команду с редакцией и отпечатком расчёта', async () => {
    const order: string[] = [];
    operations.waitForDraftAutosaveIdle.mockImplementation(async () => { order.push('autosave'); });
    operations.planSelectionRevert.mockImplementation(async () => { order.push('plan'); return plan; });
    const reload = vi.fn().mockResolvedValue(undefined);
    const refresh = vi.fn().mockResolvedValue(undefined);
    const { result } = renderHook(() => useJournalRevert(context, reload, refresh));
    await act(async () => result.current.requestSelectionRevert(selection, () => ({ draftId: 'draft', draftRevision: 7 })));
    expect(order.slice(0, 2)).toEqual(['autosave', 'plan']);
    expect(operations.planSelectionRevert).toHaveBeenCalledWith(context, 'draft', 7, selection);
    expect(result.current.confirmation).toMatchObject({ kind: 'selection', plan });
    await act(() => result.current.confirm());
    expect(operations.revertSelection).toHaveBeenCalledExactlyOnceWith(context, 'draft', 8, selection, 'print');
    expect(refresh).toHaveBeenCalledWith([], { outcome: 'unknown' });
    expect(reload).toHaveBeenCalledTimes(1);
});

it('не подтверждает отмену, пока расчёт не готов или выбор нельзя отменить', async () => {
    let resolve: (value: typeof plan) => void = () => undefined;
    operations.planSelectionRevert.mockReturnValueOnce(new Promise((done) => { resolve = done; }));
    const { result } = renderHook(() => useJournalRevert(context, vi.fn().mockResolvedValue(undefined)));
    await act(async () => result.current.requestSelectionRevert(selection, () => ({ draftId: 'draft', draftRevision: 7 })));
    await act(() => result.current.confirm());
    expect(operations.revertSelection).not.toHaveBeenCalled();
    expect(result.current.confirmation?.kind).toBe('selection');
    await act(async () => resolve({ ...plan, blockedReason: 'REVERT_DEPENDENCY_CONFLICT' }));
    await act(() => result.current.confirm());
    expect(operations.revertSelection).not.toHaveBeenCalled();
});

it('устаревший черновик при расчёте закрывает окно, перечитывает журнал и не отправляет команду', async () => {
    operations.planSelectionRevert
        .mockRejectedValueOnce({ isAxiosError: true, response: { data: { code: 'DRAFT_CHANGED' } } })
        .mockResolvedValueOnce(plan);
    const reload = vi.fn().mockResolvedValue(undefined);
    const { result } = renderHook(() => useJournalRevert(context, reload));
    await act(async () => result.current.requestSelectionRevert(selection, () => ({ draftId: 'draft', draftRevision: 7 })));
    expect(result.current.confirmation).toBeUndefined();
    expect(result.current.operationError).toContain('Черновик изменился');
    expect(reload).toHaveBeenCalledTimes(1);
    await act(async () => result.current.requestSelectionRevert(selection, () => ({ draftId: 'draft', draftRevision: 9 })));
    expect(operations.planSelectionRevert).toHaveBeenLastCalledWith(context, 'draft', 9, selection);
    expect(result.current.confirmation).toMatchObject({ plan });
    expect(operations.revertSelection).not.toHaveBeenCalled();
});

it('слишком большой выбор объясняет предел, а отказ команды не повторяется', async () => {
    operations.planSelectionRevert.mockRejectedValueOnce({
        isAxiosError: true, response: { data: { code: 'REVERT_SELECTION_TOO_LARGE' } },
    });
    const reload = vi.fn().mockResolvedValue(undefined);
    const { result } = renderHook(() => useJournalRevert(context, reload));
    await act(async () => result.current.requestSelectionRevert(selection, () => ({ draftId: 'draft', draftRevision: 7 })));
    expect(result.current.confirmation).toMatchObject({ planError: expect.stringContaining('Сузьте выбор') });

    operations.planSelectionRevert.mockResolvedValueOnce(plan);
    operations.revertSelection.mockRejectedValueOnce({
        isAxiosError: true, response: { data: { code: 'REVERT_SELECTION_STALE' } },
    });
    await act(async () => result.current.requestSelectionRevert(selection, () => ({ draftId: 'draft', draftRevision: 7 })));
    await act(() => result.current.confirm());
    expect(operations.revertSelection).toHaveBeenCalledTimes(1);
    expect(result.current.operationError).toContain('Состав отмены изменился');
});
