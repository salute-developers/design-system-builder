import { beforeEach, expect, it, vi } from 'vitest';

const mocks = vi.hoisted(() => ({ post: vi.fn(), read: vi.fn(), invalidate: vi.fn() }));
vi.mock('./http', () => ({ http: { post: mocks.post } }));
vi.mock('./editorReads', () => ({ readEditor: mocks.read, invalidateEditorReads: mocks.invalidate }));
import { VersionJournalRepository } from './versionJournalRepository';

const context = { projectId: 'p', designSystemId: 'ds', tenantId: 'theme' };
const repository = new VersionJournalRepository();
const selection = { mode: 'filter' as const, source: 'colors' as const, excludedActionIds: ['g_1'] };
beforeEach(() => {
    vi.clearAllMocks();
});

it('plans a selection without idempotency key or cache invalidation', async () => {
    const plan = { draftRevision: 4, fingerprint: 'f', selectedCount: 2, related: [], affectedSources: [], blockedReason: null };
    mocks.post.mockResolvedValue({ data: plan });
    await expect(repository.planSelectionRevert(context, 'draft', 4, selection)).resolves.toEqual(plan);
    expect(mocks.post).toHaveBeenCalledWith(expect.stringContaining('/changes/revert-selection/preview'), {
        draftId: 'draft',
        draftRevision: 4,
        selection,
    });
    expect(mocks.invalidate).not.toHaveBeenCalled();
});

it('reverts the confirmed selection with its fingerprint and a fresh idempotency key', async () => {
    mocks.post.mockResolvedValue({ data: { ok: true } });
    await repository.revertSelection(context, 'draft', 4, selection, 'f');
    expect(mocks.post).toHaveBeenCalledWith(
        expect.stringMatching(/\/changes\/revert-selection$/),
        { draftId: 'draft', draftRevision: 4, selection, fingerprint: 'f' },
        { headers: { 'Idempotency-Key': expect.any(String) } },
    );
    expect(mocks.invalidate).toHaveBeenCalledWith(context);
});
