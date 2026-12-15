import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import DocumentationPage from './DocumentationPage';
import { invalidateQueryCache, resetQueryCache } from '../../shared/data/useLoad';

const fixture = vi.hoisted(() => ({
    get: vi.fn(),
    post: vi.fn(),
    subscribe: vi.fn(),
    journal: vi.fn((_context: { versionId?: string }, _refreshKey: unknown, _enabled: boolean) => ({ total: 0 })),
}));
vi.mock('../../features/versionJournal/useJournalSummary', () => ({ useJournalSummary: fixture.journal }));
vi.mock('../../features/versionJournal/useVersionList', () => ({ useVersionList: () => ({ versions: [] }) }));
vi.mock('../../api/http', () => ({ http: { get: fixture.get, post: fixture.post } }));
vi.mock('../projects/data/projectsApi', () => ({
    projectsApi: { get: async () => ({ name: 'Project', effectiveRole: 'owner', status: 'active' }) },
}));
vi.mock('../../api/draftInvalidationStream', () => ({ subscribeToDraftInvalidations: fixture.subscribe }));
vi.mock('../../components/EditorVersionSelect', () => ({ EditorVersionSelect: () => null }));
vi.mock('./MarkdownEditor', () => ({
    MarkdownEditor: ({ value }: { value: string }) => <textarea aria-label="Markdown" value={value} readOnly />,
}));
afterEach(cleanup);
beforeEach(() => {
    resetQueryCache();
    vi.clearAllMocks();
    fixture.subscribe.mockImplementation(async () => {});
});
const page = (search = '') => {
    const router = createMemoryRouter(
        [
            {
                path: '/projects/:projectId/design-systems/:designSystemId/documentation/design.md',
                element: <DocumentationPage />,
            },
        ],
        { initialEntries: [`/projects/p/design-systems/d/documentation/design.md${search}`] },
    );
    render(<RouterProvider router={router} />);
    return router;
};

it('поздние метаданные не скрывают чужую запись между чтением документа и запуском SSE', async () => {
    let metadata!: (value: unknown) => void;
    const pending = new Promise((resolve) => {
        metadata = resolve;
    });
    let content = 'revision N';
    const document = () => ({
        documentId: 'doc',
        name: 'design.md',
        versionId: 'draft',
        editToken: content,
        content,
        readOnly: false,
        updatedAt: '',
        updatedBy: '',
    });
    fixture.get.mockImplementation(async (path: string) =>
        path.endsWith('/documents/design') ? { data: document() } : pending,
    );
    fixture.subscribe.mockImplementation(async ({ draftRevision, received }) => {
        // Тот же контракт начальной сверки, что у серверного stream: равный курсор события не даёт.
        if (draftRevision < 1) received({ scopes: ['all'] });
    });
    page();
    await waitFor(() => expect(fixture.get).toHaveBeenCalledTimes(1));
    expect(screen.queryByRole('textbox')).toBeNull();
    expect(fixture.get.mock.calls.some(([path]) => path.endsWith('/documents/design'))).toBe(false);
    expect(fixture.subscribe).not.toHaveBeenCalled();
    content = 'revision N+1';
    metadata({ data: { name: 'System', themePreviews: [], draftId: 'draft', draftRevision: 1 } });
    await waitFor(() => expect(screen.getByText('revision N+1')).toBeVisible());
    expect(fixture.subscribe.mock.calls[0][0].draftRevision).toBe(0);
});

it('обновление metadata после пустого снимка не подменяет согласованную границу создания', async () => {
    let draftId = 'A';
    fixture.get.mockImplementation(async (path: string) => {
        if (path.endsWith('/documents/design'))
            throw { response: { status: 404, data: { code: 'DOCUMENT_NOT_FOUND' } } };
        return { data: { name: 'System', themePreviews: [], draftId, draftRevision: 0 } };
    });
    fixture.post.mockRejectedValue({ response: { status: 409, data: { code: 'DRAFT_STALE', draftId: 'B' } } });
    page();
    await screen.findByRole('button', { name: 'Добавить DESIGN.md' });
    draftId = 'B';
    await act(async () => {
        invalidateQueryCache('documentation-system:p:d:draft');
    });
    await waitFor(() =>
        expect(fixture.get.mock.calls.filter(([path]) => !path.endsWith('/documents/design')).length).toBe(2),
    );
    fireEvent.click(screen.getByRole('button', { name: 'Добавить DESIGN.md' }));
    const documentPanel = screen.getByRole('region', { name: 'Документ DESIGN.md' });
    expect(await within(documentPanel).findByRole('alert')).toHaveTextContent(
        'Дизайн-система опубликована. Обновите страницу перед добавлением документа.',
    );
    expect(fixture.post.mock.calls[0][1]).toEqual({ expectedDraftId: 'A' });
});

it('metadata предыдущего маршрута не запускает документ новой ДС', async () => {
    let resolveNext!: (value: unknown) => void;
    const next = new Promise((resolve) => {
        resolveNext = resolve;
    });
    fixture.get.mockImplementation(async (path: string) => {
        if (path.endsWith('/documents/design'))
            throw { response: { status: 404, data: { code: 'DOCUMENT_NOT_FOUND' } } };
        if (path.endsWith('/other')) return next;
        return { data: { name: 'System', themePreviews: [], draftId: 'A', draftRevision: 0 } };
    });
    const router = page();
    await screen.findByRole('button', { name: 'Добавить DESIGN.md' });
    await act(async () => {
        await router.navigate('/projects/p/design-systems/other/documentation/design.md');
    });
    expect(screen.queryByRole('button', { name: 'Добавить DESIGN.md' })).toBeNull();
    expect(fixture.get.mock.calls.some(([path]) => path.endsWith('/other/documents/design'))).toBe(false);
    await act(async () => {
        resolveNext({ data: { name: 'Other', themePreviews: [], draftId: 'B', draftRevision: 0 } });
    });
    await screen.findByRole('button', { name: 'Добавить DESIGN.md' });
    fixture.post.mockResolvedValue({
        data: {
            documentId: 'doc',
            name: 'design.md',
            versionId: 'B',
            content: 'new',
            editToken: 'B',
            readOnly: false,
            updatedAt: '',
            updatedBy: '',
        },
        status: 201,
    });
    fireEvent.click(screen.getByRole('button', { name: 'Добавить DESIGN.md' }));
    await screen.findByText('new');
    expect(fixture.post.mock.calls[0][1]).toEqual({ expectedDraftId: 'B' });
});

it.each([
    { header: { designSystemId: 'd', version: '1.0.0', versionId: 'published' }, publicationId: 'published' },
    { header: { designSystemId: 'd', version: '2.0.0', versionId: 'other' }, publicationId: undefined },
    { header: undefined, publicationId: undefined },
])('сводка отсутствующего документа ограничена выбранной публикацией ($header)', async ({ header, publicationId }) => {
    fixture.get.mockImplementation(async (path: string) => {
        if (path.endsWith('/documents/design'))
            throw { response: { status: 404, data: { code: 'DOCUMENT_NOT_FOUND' } } };
        return {
            data: { name: 'System', themePreviews: [{ tenantId: 'theme' }], draftId: 'draft' },
            headers: { 'x-ds-read-context': JSON.stringify(header) },
        };
    });
    page('?version=1.0.0');
    expect(await screen.findByText('В выбранной версии документа ещё нет.')).toBeVisible();
    const enabledContexts = fixture.journal.mock.calls.filter(([, , enabled]) => enabled).map(([context]) => context);
    if (publicationId) {
        expect(enabledContexts.length).toBeGreaterThan(0);
        expect(enabledContexts.every(({ versionId }) => versionId === publicationId)).toBe(true);
    } else {
        expect(enabledContexts).toEqual([]);
    }
});
