import { act, cleanup, renderHook, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AxiosError, CanceledError, type AxiosResponse } from 'axios';
import { errorCode, useJournal } from './useJournal';
import { useJournalRevert } from './useJournalRevert';
import type { JournalActionDto, JournalActionPageDto } from '../../api/journalActionContracts';
import type { EditorContextKey } from '../../api/editorContracts';

const mocks = vi.hoisted(() => ({
    listActions: vi.fn(),
    listDefinitions: vi.fn(),
    listProjectActorLabels: vi.fn(),
    loadJournalComponentMetadata: vi.fn(),
    revertDraft: vi.fn(),
}));
vi.mock('../../api/versionJournalRepository', () => ({ versionJournalRepository: mocks }));
vi.mock('../../api/tokenRepository', () => ({ tokenRepository: mocks }));
vi.mock('../../api/journalComponentMetadata', () => mocks);
const context: EditorContextKey = { projectId: 'project', designSystemId: 'system', tenantId: 'theme' };
const components: never[] = [];
const item = (id: string, entityType = 'token-value'): JournalActionDto => ({
    actionId: id,
    grouped: false,
    entityType,
    entityId: id,
    path: null,
    sources: ['sizes'],
    operation: 'updated',
    subject: { token_id: 'token' },
    actorId: null,
    changedAt: '2026-12-02T00:00:00Z',
});
const page = (items: JournalActionDto[], nextCursor?: string, total = items.length): JournalActionPageDto => ({
    items,
    context: { designSystemId: 'system', draftId: 'draft', draftRevision: 1 },
    snapshot: 'draft/1',
    nextCursor,
    summary: { total, sources: { themes: 0, palette: 0, colors: 0, typography: 0, sizes: total, components: 0 } },
});
beforeEach(() => {
    vi.resetAllMocks();
    mocks.listActions.mockResolvedValue(page([item('value')]));
    mocks.listDefinitions.mockResolvedValue([{ id: 'token', name: 'radius', type: 'shape' }]);
    mocks.listProjectActorLabels.mockResolvedValue({});
    mocks.loadJournalComponentMetadata.mockResolvedValue({
        componentNames: {},
        referenceNames: {},
        styleVariations: {},
        stateSetStates: {},
    });
});
afterEach(cleanup);

describe('journal action pages', () => {
    it.each(['projectId', 'designSystemId', 'tenantId', 'versionId'] as const)(
        'does not use a different resource to confirm a cancelled reload (%s)', async (field) => {
            const { result, rerender } = renderHook(({ editorContext }) => useJournal(editorContext, components, 'draft:1'), {
                initialProps: { editorContext: context },
            });
            await waitFor(() => expect(result.current.loading).toBe(false));
            mocks.listActions.mockImplementationOnce((_context, { signal }: { signal: AbortSignal }) =>
                new Promise((_resolve, reject) => signal.addEventListener('abort', () => reject(new CanceledError()))),
            );
            let checked!: Promise<string>;
            act(() => { checked = result.current.reloadChecked().then(() => 'loaded', () => 'cancelled'); });
            await waitFor(() => expect(mocks.listActions).toHaveBeenCalledTimes(2));
            rerender({ editorContext: { ...context, [field]: 'other' } });
            await act(async () => { expect(await checked).toBe('cancelled'); });
            await waitFor(() => expect(result.current.loading).toBe(false));
        },
    );

    it.each([false, true])('uses the replacement filter read after revert, propagating real failures (%s)', async (failReplacement) => {
        mocks.revertDraft.mockResolvedValue({});
        const { result } = renderHook(() => {
            const journal = useJournal(context, components, 'draft:1');
            const revert = useJournalRevert(context, journal.reloadChecked);
            return { journal, revert };
        });
        await waitFor(() => expect(result.current.journal.loading).toBe(false));
        mocks.listActions.mockImplementationOnce((_context, { signal }: { signal: AbortSignal }) =>
            new Promise((_resolve, reject) => signal.addEventListener('abort', () => reject(new CanceledError()))),
        );
        if (failReplacement) mocks.listActions.mockRejectedValueOnce(new Error('offline'));
        act(() => result.current.revert.requestSourceReset('draft', 1, 'sizes', 1, ['sizes']));
        let confirmation!: Promise<void>;
        act(() => { confirmation = result.current.revert.confirm(); });
        await waitFor(() => expect(mocks.listActions).toHaveBeenCalledTimes(2));
        act(() => result.current.journal.setSource('colors'));
        await waitFor(() => expect(mocks.listActions).toHaveBeenCalledTimes(3));
        await act(() => confirmation);
        expect(result.current.revert.reverting).toBeUndefined();
        expect(result.current.revert.refreshFailed).toBe(failReplacement);
        if (!failReplacement) {
            expect(result.current.revert.operationError).toBeUndefined();
            expect(result.current.journal.loading).toBe(false);
        }
    });

    it('reuses names after value edits and rereads them after a definition changes', async () => {
        const { result } = renderHook(() => useJournal(context, components, 'draft:1'));
        await waitFor(() => expect(result.current.loading).toBe(false));
        mocks.listActions.mockResolvedValue(page([]));
        await act(() => result.current.reloadChecked());
        expect(mocks.listDefinitions).toHaveBeenCalledOnce();
        mocks.listActions.mockResolvedValue(page([item('token', 'token')]));
        await act(() => result.current.reloadChecked());
        expect(mocks.listDefinitions).toHaveBeenCalledTimes(2);
        mocks.listActions.mockResolvedValue(page([{ ...item('token', 'token'), changedAt: '2026-12-02T01:00:00Z' }]));
        await act(() => result.current.reloadChecked());
        expect(mocks.listDefinitions).toHaveBeenCalledTimes(3);
    });

    it('keeps a legacy standalone style and attachment in one server row', async () => {
        mocks.listActions.mockResolvedValue(
            page([
                {
                    ...item('style-action', 'style'),
                    entityId: 'style',
                    operation: 'created',
                    sources: ['components'],
                    subject: { name: 'large', variation_id: 'axis' },
                    relatedSubject: {
                        entityType: 'appearance-variation-value',
                        entityId: 'link',
                        subject: { style_id: 'style' },
                    },
                },
            ]),
        );
        const { result } = renderHook(() => useJournal(context, components, 'draft:1'));
        await waitFor(() => expect(result.current.loading).toBe(false));
        expect(result.current.actions).toHaveLength(1);
        expect(result.current.actions[0].changes.map((change) => change.entityType)).toEqual([
            'appearance-variation-value',
            'style',
        ]);
        expect(result.current.total).toBe(1);
    });

    it('names color batches after the family instead of an arbitrary derived member', async () => {
        mocks.listDefinitions.mockResolvedValue([
            { id: 'base', name: 'text.default.accent', displayName: 'textAccent', type: 'color' },
            { id: 'hover', name: 'text.on-dark.accent-hover', displayName: 'onDarkTextAccentHover', type: 'color' },
            { id: 'inverse', name: 'text.inverse.accent', displayName: 'inverseTextAccent', type: 'color' },
        ]);
        mocks.listActions.mockResolvedValue(
            page([
                { ...item('g_dark'), grouped: true, sources: ['colors'], subject: { token_id: 'hover', mode: 'dark' } },
                {
                    ...item('g_light'),
                    grouped: true,
                    sources: ['colors'],
                    subject: { token_id: 'inverse', mode: 'light' },
                },
            ]),
        );
        const { result } = renderHook(() => useJournal(context, components, 'draft:1'));
        await waitFor(() => expect(result.current.loading).toBe(false));
        expect(result.current.actions.map((action) => action.title)).toEqual(['Цвет: textAccent', 'Цвет: textAccent']);
        expect(result.current.actions.map((action) => action.changes[0].currentValue?.token_id)).toEqual([
            'hover',
            'inverse',
        ]);
        expect(result.current.actions.map((action) => action.key)).toEqual(['g_dark', 'g_light']);
        expect(result.current.total).toBe(2);
        expect(result.current.actions.map((action) => action.navigation.search)).toEqual([
            '?tokenId=base',
            '?tokenId=base',
        ]);
    });

    it('does not read a hidden journal', async () => {
        const { rerender } = renderHook(({ enabled }) => useJournal(context, components, 'draft:1', false, enabled), {
            initialProps: { enabled: false },
        });
        await act(async () => {});
        expect(mocks.listActions).not.toHaveBeenCalled();
        rerender({ enabled: true });
        await waitFor(() => expect(mocks.listActions).toHaveBeenCalledOnce());
    });

    it('keeps the first page totals while appending the next page', async () => {
        mocks.listActions.mockResolvedValueOnce(page([item('one')], 'next', 17));
        const { result } = renderHook(() => useJournal(context, components, 'draft:1'));
        await waitFor(() => expect(result.current.total).toBe(17));
        mocks.listActions.mockResolvedValueOnce({ ...page([item('two')]), summary: null });
        await act(() => result.current.loadMore());
        expect(result.current.actions.map((action) => action.key)).toEqual(['one', 'two']);
        expect(result.current.total).toBe(17);
        expect(mocks.listActions).toHaveBeenLastCalledWith(context, expect.objectContaining({ cursor: 'next' }));
    });

    it('keeps component labels when the next page contains only tokens', async () => {
        const metadata = {
            componentNames: { component: 'Button' },
            referenceNames: { gap: 'Gap', style: 'm' },
            styleVariations: { style: 'size' },
            stateSetStates: {},
        };
        mocks.loadJournalComponentMetadata.mockResolvedValue(metadata);
        mocks.listActions.mockResolvedValueOnce(page([{
            ...item('component-value', 'variation-property-value'),
            sources: ['components'],
            subject: { component_id: 'component', property_id: 'gap', style_id: 'style' },
            preview: { path: '/value', before: '16', after: '18' },
        }], 'next', 2));
        const { result } = renderHook(() => useJournal(context, components, 'draft:1'));
        await waitFor(() => expect(result.current.loading).toBe(false));
        expect(result.current.componentMetadata).toEqual(metadata);
        const firstAction = result.current.actions[0];
        mocks.listActions.mockResolvedValueOnce({ ...page([item('token-value')]), summary: null });

        await act(() => result.current.loadMore());

        expect(result.current.componentMetadata).toEqual(metadata);
        expect(result.current.actions[0].title).toBe(firstAction.title);
        expect(result.current.actions[0].changedFields).toEqual(firstAction.changedFields);
        expect(mocks.loadJournalComponentMetadata).toHaveBeenCalledOnce();
    });

    it('keeps loaded rows and snapshot on stale continuation until explicit refresh', async () => {
        mocks.listActions.mockResolvedValueOnce(page([item('old')], 'next', 17));
        const { result } = renderHook(() => useJournal(context, components, 'draft:1'));
        await waitFor(() => expect(result.current.total).toBe(17));
        mocks.listActions.mockRejectedValueOnce(
            new AxiosError('stale', undefined, undefined, undefined, {
                status: 409,
                data: { code: 'JOURNAL_SNAPSHOT_STALE' },
            } as AxiosResponse),
        );
        mocks.listActions.mockResolvedValueOnce({ ...page([item('new')]), snapshot: 'draft/2' });
        await act(() => result.current.loadMore());
        expect(result.current.actions.map((action) => action.key)).toEqual(['old']);
        expect(result.current.actionPage?.snapshot).not.toBe('draft/2');
        expect(result.current.stale).toBe(true);
        expect(mocks.listActions).toHaveBeenCalledTimes(2);
        await act(() => result.current.loadMore());
        expect(mocks.listActions).toHaveBeenCalledTimes(2);
        await act(() => result.current.reload());
        expect(result.current.actions.map((action) => action.key)).toEqual(['new']);
        expect(result.current.stale).toBe(false);
        expect(result.current.actionPage?.snapshot).toBe('draft/2');
    });

    it('keeps all loaded pages on background editor refresh and refreshes only on request', async () => {
        mocks.listActions.mockResolvedValueOnce(page([item('first')], 'next', 17));
        const { result, rerender } = renderHook(({ refresh }) => useJournal(context, components, refresh), {
            initialProps: { refresh: 'draft:1' },
        });
        await waitFor(() => expect(result.current.total).toBe(17));
        mocks.listActions.mockResolvedValueOnce(page([item('second')], null, 17));
        await act(() => result.current.loadMore());
        rerender({ refresh: 'draft:2' });
        await waitFor(() => expect(result.current.stale).toBe(true));
        expect(result.current.actions.map((action) => action.key)).toEqual(['first', 'second']);
        expect(mocks.listActions).toHaveBeenCalledTimes(2);
    });

    it('recognizes safe backend error envelopes', () => {
        for (const key of ['code', 'error']) {
            const failure = new AxiosError('stale', undefined, undefined, undefined, {
                status: 409,
                data: { [key]: 'JOURNAL_SNAPSHOT_STALE' },
            } as AxiosResponse);
            expect(errorCode(failure)).toBe('JOURNAL_SNAPSHOT_STALE');
        }
    });

    it('discards a list continuation completed after a notification and preserves its cursor', async () => {
        mocks.listActions.mockResolvedValueOnce(page([item('first')], 'next', 17));
        const { result } = renderHook(() => useJournal(context, components, 'draft:1'));
        await waitFor(() => expect(result.current.loading).toBe(false));
        let finish!: (value: JournalActionPageDto) => void;
        mocks.listActions.mockImplementationOnce(() => new Promise((resolve) => { finish = resolve; }));
        let continuation!: Promise<void>;
        act(() => { continuation = result.current.loadMore(); });
        await act(() => result.current.notifyChanged());
        await act(async () => {
            finish(page([item('second')], 'later', 17));
            await continuation;
        });
        expect(result.current.actions.map((action) => action.key)).toEqual(['first']);
        expect(result.current.actionPage?.nextCursor).toBe('next');
        expect(result.current.loadingMore).toBe(false);
        expect(result.current.stale).toBe(true);
    });

    it.each([false, true])('keeps a newer notification stale when an older read finishes (initial=%s)', async (initial) => {
        let finish!: (tokens: unknown[]) => void;
        const delayDefinitions = () => {
            mocks.listDefinitions.mockImplementationOnce(() => new Promise((resolve) => { finish = resolve; }));
            mocks.listActions.mockResolvedValueOnce(page([item('new-definition', 'token')], 'next'));
        };
        if (initial) delayDefinitions();
        const { result } = renderHook(() => useJournal(context, components, 'draft:1'));
        let read: Promise<void> | undefined;
        if (!initial) {
            await waitFor(() => expect(result.current.loading).toBe(false));
            delayDefinitions();
            act(() => { read = result.current.reloadChecked(); });
        }
        await waitFor(() => expect(finish).toBeDefined());
        let notice!: Promise<void>;
        act(() => { notice = result.current.notifyChanged(); });
        await act(async () => { finish([]); await read; await notice; });
        expect(result.current.stale).toBe(true);
        const calls = mocks.listActions.mock.calls.length;
        await act(() => result.current.loadMore());
        expect(mocks.listActions).toHaveBeenCalledTimes(calls);
        await act(() => result.current.reloadChecked());
        expect(result.current.stale).toBe(false);
    });
});
