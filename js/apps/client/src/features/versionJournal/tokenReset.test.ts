import { act, renderHook } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { DraftTokenTarget } from '../../api/editorContracts';

const repository = vi.hoisted(() => ({ listTokenTargets: vi.fn(), revertAddressed: vi.fn(), revertAction: vi.fn() }));
vi.mock('../../api/versionJournalRepository', () => ({ versionJournalRepository: repository }));
vi.mock('../../api/draftAutosaveActivity', () => ({ waitForDraftAutosaveIdle: vi.fn().mockResolvedValue(undefined) }));

import { resetTokenChanges, TokenResetError, useTokenReset } from './tokenReset';

const context = { projectId: 'p', designSystemId: 'ds', tenantId: 'theme-a' };
const change = (id: string, patch: Partial<DraftTokenTarget> = {}): DraftTokenTarget => ({
    entityType: 'token-value',
    entityId: `value-${id}`,
    operation: 'updated',
    expectedRevision: 1,
    ...patch,
});
const scoped = (targets: DraftTokenTarget[]) => ({ draftId: 'draft', targets });

describe('tokenReset', () => {
    beforeEach(() => {
        repository.listTokenTargets.mockReset();
        repository.revertAddressed.mockReset().mockResolvedValue(undefined);
        repository.revertAction.mockReset().mockResolvedValue(undefined);
    });

    it('reads scoped targets and sends addresses in server order', async () => {
        const targets = [change('2'), change('1', { entityType: 'token', entityId: 't1' })];
        repository.listTokenTargets.mockResolvedValue(scoped(targets));
        expect(await resetTokenChanges(context, new Set(['t1']))).toBe(2);
        expect(repository.listTokenTargets).toHaveBeenCalledWith(context, new Set(['t1']), undefined);
        expect(repository.revertAddressed).toHaveBeenCalledExactlyOnceWith(context, 'draft', targets);
    });

    it('does not mutate empty selection and chunks large target sets', async () => {
        repository.listTokenTargets.mockResolvedValue(scoped([]));
        expect(await resetTokenChanges(context, new Set(['t1']))).toBe(0);
        expect(repository.revertAddressed).not.toHaveBeenCalled();
        const targets = Array.from({ length: 201 }, (_, i) => change(String(i)));
        repository.listTokenTargets.mockResolvedValue(scoped(targets));
        expect(await resetTokenChanges(context, new Set(['t1']))).toBe(201);
        expect(repository.revertAddressed.mock.calls.map(([, , batch]) => batch.length)).toEqual([200, 1]);
    });

    it('rejects created definitions before any mutation', async () => {
        repository.listTokenTargets.mockResolvedValue(
            scoped([change('1'), change('2', { entityType: 'token', operation: 'created' })]),
        );
        await expect(resetTokenChanges(context, new Set(['t1']))).rejects.toBeInstanceOf(TokenResetError);
        expect(repository.revertAddressed).not.toHaveBeenCalled();
    });

    it('checks grouped targets beyond the first mutation batch and offers the complete group', async () => {
        const targets = Array.from({ length: 401 }, (_, index) => change(String(index)));
        targets[400].actionId = 'g_batch';
        repository.listTokenTargets.mockResolvedValue(scoped(targets));
        const attempted = vi.fn();
        await expect(resetTokenChanges(context, new Set(['t1']), attempted)).rejects.toMatchObject({
            actionId: 'g_batch',
        });
        expect(attempted).not.toHaveBeenCalled();
        expect(repository.revertAddressed).not.toHaveBeenCalled();
        const { result } = renderHook(() => useTokenReset(context, vi.fn()));
        await act(() => result.current.reset(new Set(['t1'])));
        expect(result.current.groupActionId).toBe('g_batch');
        expect(result.current.error).not.toContain('частично');
        expect(result.current.busy).toBe(false);
    });

    it('reverts a contained group once even when it exceeds the addressed batch limit', async () => {
        const members = Array.from({ length: 401 }, (_, index) => change(String(index), {
            actionId: 'g_batch', actionFingerprint: 'batch/7',
        }));
        repository.listTokenTargets.mockResolvedValue(scoped(members));
        const attempted = vi.fn();
        expect(await resetTokenChanges(context, new Set(['t1']), attempted)).toBe(401);
        expect(repository.revertAction).toHaveBeenCalledExactlyOnceWith(context, 'g_batch', 'draft', 'batch/7');
        expect(repository.revertAddressed).not.toHaveBeenCalled();
        expect(attempted).toHaveBeenCalledExactlyOnceWith(members);
    });

    it('preflights all group fingerprints before reverting any group', async () => {
        repository.listTokenTargets.mockResolvedValue(scoped([
            change('1', { actionId: 'g_first', actionFingerprint: 'first/1' }),
            change('2', { actionId: 'g_second', actionFingerprint: 'second/1' }),
            change('3', { actionId: 'g_second', actionFingerprint: 'second/2' }),
        ]));
        await expect(resetTokenChanges(context, new Set(['t1']))).rejects.toBeInstanceOf(TokenResetError);
        expect(repository.revertAction).not.toHaveBeenCalled();
        expect(repository.revertAddressed).not.toHaveBeenCalled();
    });

    it('does not delete a newly created definition through an eligible group reset', async () => {
        repository.listTokenTargets.mockResolvedValue(scoped([change('1', {
            entityType: 'token', operation: 'created', actionId: 'g_batch', actionFingerprint: 'batch/1',
        })]));
        await expect(resetTokenChanges(context, new Set(['t1']))).rejects.toThrow('Токен создан');
        expect(repository.revertAction).not.toHaveBeenCalled();
    });

    it('refreshes successful and unknown batches without sending remaining targets', async () => {
        const targets = Array.from({ length: 401 }, (_, i) => change(String(i)));
        repository.listTokenTargets.mockResolvedValue(scoped(targets));
        repository.revertAddressed.mockResolvedValueOnce(undefined).mockRejectedValueOnce(new Error('lost response'));
        const onDone = vi.fn();
        const { result } = renderHook(() => useTokenReset(context, onDone));
        await act(() => result.current.reset(new Set(['t1'])));
        expect(repository.revertAddressed).toHaveBeenCalledTimes(2);
        expect(onDone).toHaveBeenCalledWith(targets.slice(0, 400), { outcome: 'unknown' });
        expect(result.current.error).toBeTruthy();
        expect(result.current.error).toContain('частично');
        expect(result.current.busy).toBe(false);
    });

    it('warns about a partial reset after a later group fails and reloads attempted groups', async () => {
        const first = change('first', { actionId: 'g_first', actionFingerprint: 'first/1' });
        const second = change('second', { actionId: 'g_second', actionFingerprint: 'second/1' });
        const third = change('third', { actionId: 'g_third', actionFingerprint: 'third/1' });
        repository.listTokenTargets.mockResolvedValue(scoped([first, second, third, change('single')]));
        repository.revertAction.mockResolvedValueOnce(undefined).mockRejectedValueOnce(new Error('group failed'));
        const onDone = vi.fn();
        const { result } = renderHook(() => useTokenReset(context, onDone));
        await act(() => result.current.reset(new Set(['t1'])));
        expect(repository.revertAction.mock.calls).toEqual([
            [context, 'g_first', 'draft', 'first/1'],
            [context, 'g_second', 'draft', 'second/1'],
        ]);
        expect(repository.revertAddressed).not.toHaveBeenCalled();
        expect(onDone).toHaveBeenCalledExactlyOnceWith([first, second], { outcome: 'unknown' });
        expect(result.current.error).toContain('частично');
    });

    it('preserves the partial reset warning while retrying reads without repeating any mutations', async () => {
        const group = change('group', { actionId: 'g_first', actionFingerprint: 'first/1' });
        const single = change('single');
        repository.listTokenTargets.mockResolvedValue(scoped([group, single]));
        repository.revertAddressed.mockRejectedValueOnce(new Error('response lost'));
        const refresh = vi.fn()
            .mockRejectedValueOnce(new Error('read failed'))
            .mockRejectedValueOnce(new Error('read failed again'))
            .mockResolvedValue(undefined);
        const { result } = renderHook(() => useTokenReset(context, refresh));
        await act(() => result.current.reset(new Set(['t1'])));
        expect(result.current.refreshFailed).toBe(true);
        expect(result.current.error).toContain('частично');
        expect(result.current.error).toContain('Не удалось обновить данные');
        await act(() => result.current.reset(new Set(['t2'])));
        expect(result.current.error).toContain('частично');
        expect(result.current.error).toContain('Сначала повторите загрузку');
        await act(() => result.current.retryRefresh());
        expect(result.current.refreshFailed).toBe(true);
        expect(result.current.error).toContain('частично');
        expect(result.current.error).toContain('Не удалось обновить данные');
        await act(() => result.current.retryRefresh());
        expect(result.current.refreshFailed).toBe(false);
        expect(result.current.error).toContain('частично');
        expect(repository.revertAction).toHaveBeenCalledTimes(1);
        expect(repository.revertAddressed).toHaveBeenCalledTimes(1);
        expect(repository.listTokenTargets).toHaveBeenCalledTimes(1);
        expect(refresh.mock.calls).toEqual([
            [[group, single], { outcome: 'unknown' }],
            [[group, single], { outcome: 'unknown' }],
            [[group, single], { outcome: 'unknown' }],
        ]);
    });

    it('waits for refresh and releases busy on refresh failure without another mutation', async () => {
        repository.listTokenTargets.mockResolvedValue(scoped([change('1')]));
        let rejectRefresh!: (cause: Error) => void;
        const refresh = new Promise<void>((_, reject) => {
            rejectRefresh = reject;
        });
        const { result } = renderHook(() => useTokenReset(context, () => refresh));
        let pending!: Promise<void>;
        await act(async () => {
            pending = result.current.reset(new Set(['t1']));
            await Promise.resolve();
        });
        expect(result.current.busy).toBe(true);
        await act(async () => {
            rejectRefresh(new Error('failed'));
            await pending;
        });
        expect(result.current.busy).toBe(false);
        expect(result.current.error).toBeTruthy();
        expect(repository.revertAddressed).toHaveBeenCalledTimes(1);
    });

    it('retries only the general read after a response lost after commit', async () => {
        repository.listTokenTargets.mockResolvedValue(scoped([change('1')]));
        repository.revertAddressed.mockRejectedValueOnce(new Error('response lost after commit'));
        const refresh = vi.fn().mockRejectedValueOnce(new Error('read failed')).mockResolvedValue(undefined);
        const { result } = renderHook(() => useTokenReset(context, refresh));
        await act(() => result.current.reset(new Set(['t1'])));
        expect(result.current.refreshFailed).toBe(true);
        await act(() => result.current.retryRefresh());
        expect(result.current.refreshFailed).toBe(false);
        expect(repository.revertAddressed).toHaveBeenCalledTimes(1);
        expect(repository.listTokenTargets).toHaveBeenCalledTimes(1);
        expect(refresh.mock.calls).toEqual([
            [[change('1')], { outcome: 'unknown' }],
            [[change('1')], { outcome: 'unknown' }],
        ]);
    });

    it('blocks another token reset until the failed refresh is explicitly retried', async () => {
        repository.listTokenTargets.mockResolvedValue(scoped([change('1')]));
        const refresh = vi.fn().mockRejectedValueOnce(new Error('read failed')).mockResolvedValue(undefined);
        const { result } = renderHook(() => useTokenReset(context, refresh));
        await act(() => result.current.reset(new Set(['t1'])));
        await act(() => result.current.reset(new Set(['t2'])));
        expect(result.current.refreshFailed).toBe(true);
        expect(result.current.error).toContain('Сначала повторите загрузку');
        expect(refresh).toHaveBeenCalledTimes(1);
        expect(repository.revertAddressed).toHaveBeenCalledTimes(1);
        await act(() => result.current.retryRefresh());
        expect(result.current.refreshFailed).toBe(false);
        repository.listTokenTargets.mockResolvedValue(scoped([change('2')]));
        await act(() => result.current.reset(new Set(['t2'])));
        expect(repository.listTokenTargets).toHaveBeenLastCalledWith(context, new Set(['t2']), undefined);
        expect(repository.revertAddressed).toHaveBeenLastCalledWith(context, 'draft', [change('2')]);
    });

    it('prevents duplicate clicks before rerender and forwards known draft', async () => {
        repository.listTokenTargets.mockResolvedValue(scoped([change('1')]));
        const { result } = renderHook(() => useTokenReset(context, vi.fn(), 'draft'));
        await act(async () => {
            await Promise.all([result.current.reset(new Set(['t1'])), result.current.reset(new Set(['t1']))]);
        });
        expect(repository.listTokenTargets).toHaveBeenCalledExactlyOnceWith(context, new Set(['t1']), 'draft');
        expect(repository.revertAddressed).toHaveBeenCalledTimes(1);
    });
    it('reloads context after failed discovery and retries with the fresh draft', async () => {
        repository.listTokenTargets
            .mockRejectedValueOnce({ response: { status: 409, data: { code: 'DRAFT_CHANGED' } } })
            .mockResolvedValueOnce({ draftId: 'fresh', targets: [change('1')] });
        let draftId = 'stale';
        const reload = vi.fn(() => {
            draftId = 'fresh';
        });
        const onDone = vi.fn();
        const { result, rerender } = renderHook(() => useTokenReset(context, onDone, draftId, reload));
        await act(() => result.current.reset(new Set(['t1'])));
        expect(reload).toHaveBeenCalledTimes(1);
        expect(onDone).not.toHaveBeenCalled();
        expect(repository.revertAddressed).not.toHaveBeenCalled();
        rerender();
        await act(() => result.current.reset(new Set(['t1'])));
        expect(repository.listTokenTargets).toHaveBeenLastCalledWith(context, new Set(['t1']), 'fresh');
        expect(repository.revertAddressed).toHaveBeenCalledWith(context, 'fresh', [change('1')]);
        expect(result.current.error).toBeNull();
    });

    it('keeps an empty successful discovery local without reloading the editor', async () => {
        repository.listTokenTargets.mockResolvedValueOnce(scoped([]));
        const reload = vi.fn();
        const onDone = vi.fn();
        const { result } = renderHook(() => useTokenReset(context, onDone, 'draft', reload));
        await act(() => result.current.reset(new Set(['t1'])));
        expect(reload).not.toHaveBeenCalled();
        expect(onDone).toHaveBeenCalledWith([]);
    });
});
