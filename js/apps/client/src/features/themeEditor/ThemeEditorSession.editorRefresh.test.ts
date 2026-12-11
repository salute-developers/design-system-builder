import { afterEach, expect, it, vi } from 'vitest';

import type { ThemeEditorSnapshot } from '../../api/editorContracts';
import type { DraftInvalidationEvent } from '../../api/draftInvalidationStream';
import type { EditorSectionData } from './EditorSectionData';

/** Поток инвалидации подменяется: тест сам доставляет событие и считает отписки от просьбы перечитать редактор. */
const stream = vi.hoisted(() => ({
    received: undefined as ((event: DraftInvalidationEvent) => void) | undefined,
    refreshUnsubscribed: 0,
}));

vi.mock('../../api/draftInvalidationStream', async (importOriginal) => {
    const actual = await importOriginal<typeof import('../../api/draftInvalidationStream')>();
    return {
        ...actual,
        subscribeToDraftInvalidations: vi.fn(
            async ({ received }: { received: (event: DraftInvalidationEvent) => void }) => {
                stream.received = received;
            },
        ),
        subscribeEditorDataRefresh: (...args: Parameters<typeof actual.subscribeEditorDataRefresh>) => {
            const unsubscribe = actual.subscribeEditorDataRefresh(...args);
            return () => {
                stream.refreshUnsubscribed++;
                unsubscribe();
            };
        },
    };
});

const { requestEditorDataRefresh, subscribeEditorDataInvalidation } = await import('../../api/draftInvalidationStream');
const { ThemeEditorSession } = await import('./ThemeEditorSession');

const context = { projectId: 'refresh-scope', designSystemId: 'ds', tenantId: 'theme' };

const snapshot = (): ThemeEditorSnapshot =>
    ({
        editRevision: 0,
        designSystem: { draftId: 'draft-1', draftRevision: 3 },
        tokenIdsByName: {},
        tokenValueRevisionsByKey: {},
        componentsData: [],
        composeComponentsData: [],
    }) as unknown as ThemeEditorSnapshot;

const event = (draftRevision: number): DraftInvalidationEvent => ({
    designSystemId: 'ds',
    draftId: 'draft-1',
    draftRevision,
    actorId: 'other',
    clientId: null,
    changedAt: '2026-12-08T00:00:00Z',
    scopes: ['theme-tokens'],
});

afterEach(() => {
    stream.received = undefined;
    stream.refreshUnsubscribed = 0;
});

const start = () => {
    const sections = {
        activeSection: 'colors',
        invalidate: vi.fn(),
        acceptDraftCursor: vi.fn(),
        activate: vi.fn().mockResolvedValue(undefined),
    } as unknown as EditorSectionData;
    const controller = new AbortController();
    const session = new ThemeEditorSession({
        context,
        snapshot: snapshot(),
        signal: controller.signal,
        sections,
        onSaved: vi.fn(),
        onStatus: vi.fn(),
        onSnapshot: vi.fn(),
        onDisposed: vi.fn(),
    });
    session.start();
    return { sections, controller };
};

it('по просьбе перечитать редактор обновляет все разделы один раз', async () => {
    const notified = vi.fn();
    const unsubscribe = subscribeEditorDataInvalidation(context, notified);
    const { sections, controller } = start();
    try {
        requestEditorDataRefresh(context);
        await vi.waitFor(() => expect(sections.activate).toHaveBeenCalledOnce());

        expect(sections.invalidate).toHaveBeenCalledWith(new Set(['all']), undefined);
        // Разделы уведомляет только общий путь перечитывания, без второго уведомления.
        expect(notified).toHaveBeenCalledOnce();
        expect(notified).toHaveBeenCalledWith(new Set(['all']), undefined);
    } finally {
        unsubscribe();
        controller.abort();
    }
});

it('после события потока просьба перечитать не принимает курсор этого события повторно', async () => {
    const { sections, controller } = start();
    try {
        await vi.waitFor(() => expect(stream.received).toBeDefined());
        stream.received?.(event(4));
        await vi.waitFor(() => expect(sections.activate).toHaveBeenCalledOnce());
        expect(sections.acceptDraftCursor).toHaveBeenCalledOnce();
        expect(sections.acceptDraftCursor).toHaveBeenCalledWith('draft-1', 4);

        requestEditorDataRefresh(context);
        await vi.waitFor(() => expect(sections.activate).toHaveBeenCalledTimes(2));
        expect(sections.acceptDraftCursor).toHaveBeenCalledOnce();
    } finally {
        controller.abort();
    }
});

it('закрытая сессия отписывается от просьбы перечитать', async () => {
    const { sections, controller } = start();
    controller.abort();
    expect(stream.refreshUnsubscribed).toBe(1);
    requestEditorDataRefresh(context);
    await Promise.resolve();
    expect(sections.activate).not.toHaveBeenCalled();
});
