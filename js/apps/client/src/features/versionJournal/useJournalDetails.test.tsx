import { act, cleanup, renderHook, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { AxiosError, type AxiosResponse } from 'axios';
import type { JournalActionDetailsDto } from '../../api/journalActionContracts';
import type { JournalActionViewModel } from './journalPresenter';
import type { TokenDefinitionDto } from '../../api/editorContracts';

const mocks = vi.hoisted(() => ({ actionDetails: vi.fn(), listPalette: vi.fn() }));
vi.mock('../../api/versionJournalRepository', () => ({ versionJournalRepository: mocks }));
vi.mock('../../api/tokenRepository', () => ({ tokenRepository: mocks }));

import { useJournalDetails } from './useJournalDetails';

const context = { projectId: 'project', designSystemId: 'system', tenantId: 'theme' };
const presentation = { tokens: [], components: [], actorLabels: {} };
const action = {
    key: 'g_group',
    changes: [],
    canRevert: true,
    serverAction: { item: { actionId: 'g_group', grouped: true }, snapshot: 'draft/1', context: { draftId: 'draft' } },
} as unknown as JournalActionViewModel;
const page: JournalActionDetailsDto = {
    actionId: action.key,
    snapshot: 'draft/1',
    context: { designSystemId: 'system', draftId: 'draft' },
    fingerprint: 'group/1',
    nextCursor: 'next',
    items: [
        {
            changeId: 'value',
            entityType: 'token-value',
            entityId: 'value',
            versionId: 'draft',
            operation: 'updated',
            previousValue: { token_id: 'token', value: [1] },
            currentValue: { token_id: 'token', value: [2] },
            changedPaths: ['/value'],
            actorId: null,
            changedAt: '2026-12-02T00:00:00Z',
            editRevision: 1,
        },
    ],
};
const stale = () =>
    new AxiosError('stale', undefined, undefined, undefined, {
        status: 409,
        data: { code: 'JOURNAL_SNAPSHOT_STALE' },
    } as AxiosResponse);

beforeEach(() => vi.resetAllMocks());
afterEach(cleanup);

it('restarts the list when opening details of an expired snapshot', async () => {
    mocks.actionDetails.mockRejectedValue(stale());
    const reload = vi.fn().mockResolvedValue(undefined);
    const { result } = renderHook(() => useJournalDetails(context, action, presentation, reload));
    await waitFor(() => expect(reload).toHaveBeenCalledOnce());
    expect(result.current.action).toBeUndefined();
    expect(result.current.hasMore).toBe(false);
    expect(mocks.actionDetails).toHaveBeenCalledOnce();
});

it('clears loaded details and restarts the current list when a continuation expires', async () => {
    mocks.actionDetails.mockResolvedValueOnce(page).mockRejectedValueOnce(stale());
    const firstReload = vi.fn();
    const currentReload = vi.fn().mockResolvedValue(undefined);
    const { result, rerender } = renderHook(({ reload }) => useJournalDetails(context, action, presentation, reload), {
        initialProps: { reload: firstReload },
    });
    await waitFor(() => expect(result.current.action).toBeDefined());
    rerender({ reload: currentReload });
    await act(() => result.current.loadMore());
    expect(currentReload).toHaveBeenCalledOnce();
    expect(firstReload).not.toHaveBeenCalled();
    expect(result.current.action).toBeUndefined();
    expect(result.current.hasMore).toBe(false);
    expect(mocks.actionDetails).toHaveBeenLastCalledWith(
        context,
        action.key,
        'draft/1',
        expect.objectContaining({ cursor: 'next' }),
    );
});

it('keeps the family heading while naming the exact changed member in batch details', async () => {
    const token: TokenDefinitionDto = {
        id: 'token',
        designSystemId: 'system',
        name: 'text.on-dark.accent-hover',
        type: 'color',
        displayName: 'onDarkTextAccentHover',
        description: null,
        enabled: true,
    };
    const selected = { ...action, title: 'Цвет: textAccent' };
    mocks.actionDetails.mockResolvedValue({
        ...page,
        items: [
            {
                ...page.items[0],
                previousValue: { token_id: 'token', platform: 'web', value: ['#112233'] },
                currentValue: { token_id: 'token', platform: 'web', value: ['#445566'] },
            },
        ],
    });
    const { result } = renderHook(() =>
        useJournalDetails(context, selected, { ...presentation, tokens: [token] }, vi.fn()),
    );
    await waitFor(() => expect(result.current.action).toBeDefined());
    expect(result.current.action?.title).toBe('Цвет: textAccent');
    expect(result.current.action?.changedFields.some((field) => field.tokenId === token.id)).toBe(true);
    expect(result.current.action?.changes[0].entityId).toBe('value');
});
