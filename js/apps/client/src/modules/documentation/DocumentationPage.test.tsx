import { StrictMode } from 'react';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest';
import DocumentationPage from './DocumentationPage';
const fixture = vi.hoisted(() => ({
    role: 'owner',
    status: 'active',
    doc: {
        documentId: 'doc',
        name: 'design.md',
        content: '# Test',
        editToken: 'token',
        readOnly: false,
        versionId: 'draft',
        updatedAt: '',
        updatedBy: '',
    },
    get: vi.fn(),
    put: vi.fn(),
    post: vi.fn(),
}));
vi.mock('../../features/versionJournal/useJournalSummary', () => ({ useJournalSummary: () => ({ total: 0 }) }));
vi.mock('../../features/versionJournal/useVersionList', () => ({ useVersionList: () => ({ versions: [] }) }));
vi.mock('../../api/http', () => ({ http: { get: fixture.get, put: fixture.put, post: fixture.post } }));
vi.mock('../../shared/data/useLoad', () => ({
    useLoad: (_loader: unknown, _deps: unknown, key?: string) => ({
        data: key?.startsWith('project:')
            ? { name: 'Project', effectiveRole: fixture.role, status: fixture.status }
            : { name: 'System', themePreviews: [], draftId: 'draft', draftRevision: 0 },
    }),
}));
vi.mock('../../api/draftInvalidationStream', () => ({ subscribeToDraftInvalidations: vi.fn(async () => {}) }));
vi.mock('../../components/EditorVersionSelect', () => ({ EditorVersionSelect: () => <div>Версия редактора</div> }));
vi.mock('./MarkdownEditor', () => ({
    MarkdownEditor: ({
        value,
        onChange,
        disabled,
        preview,
        onTogglePreview,
    }: {
        value: string;
        onChange: (value: string) => void;
        disabled: boolean;
        preview: boolean;
        onTogglePreview: () => void;
    }) => (
        <>
            <button onClick={onTogglePreview}>{preview ? 'Скрыть предпросмотр' : 'Показать предпросмотр'}</button>
            <textarea
                aria-label="Исходный Markdown DESIGN.md"
                value={value}
                onChange={(event) => onChange(event.target.value)}
                disabled={disabled}
            />
        </>
    ),
}));
afterEach(cleanup);
const page = (version = '') =>
    render(
        <StrictMode>
            <MemoryRouter initialEntries={[`/projects/p/design-systems/d/documentation/design.md${version}`]}>
                <Routes>
                    <Route
                        path="/projects/:projectId/design-systems/:designSystemId/documentation/design.md"
                        element={<DocumentationPage />}
                    />
                </Routes>
            </MemoryRouter>
        </StrictMode>,
    );
beforeEach(() => {
    vi.clearAllMocks();
    fixture.role = 'owner';
    fixture.status = 'active';
    fixture.doc = { ...fixture.doc, content: '# Test', versionId: 'draft', readOnly: false, editToken: 'token' };
    fixture.get.mockResolvedValue({ data: fixture.doc });
    fixture.put.mockImplementation(async (_path, body) => ({
        data: { ...fixture.doc, content: body.content, editToken: 'next' },
    }));
});
describe('страница документации', () => {
    it('сохраняет оболочку и скелетон при загрузке содержимого документа', async () => {
        let complete!: (value: { data: typeof fixture.doc }) => void;
        fixture.get.mockImplementation(() => new Promise((resolve) => { complete = resolve; }));
        const { container } = page();
        expect(screen.getByRole('status', { name: 'Загрузка документации' })).toBeVisible();
        expect(screen.getByRole('complementary', { name: 'Файлы документации' })).toHaveTextContent('DESIGN.md');
        expect(container.querySelector('[data-skeleton]')).toBeInTheDocument();
        complete({ data: fixture.doc });
        expect(await screen.findByRole('heading', { name: 'Test' })).toBeVisible();
        expect(screen.queryByRole('status', { name: 'Загрузка документации' })).toBeNull();
    });
    it('открывает просмотр и включает редактор явно без обязательной темы, включая StrictMode', async () => {
        page();
        expect(await screen.findByRole('heading', { name: 'Test' })).toBeVisible();
        expect(screen.queryByRole('textbox')).toBeNull();
        fireEvent.click(screen.getByRole('button', { name: 'Редактировать' }));
        expect(screen.getByRole('textbox')).toHaveValue('# Test');
        expect(screen.getByRole('complementary', { name: 'Файлы документации' })).toHaveTextContent('DESIGN.md');
        expect(fixture.get.mock.calls.every(([path]) => String(path).endsWith('/documents/design'))).toBe(true);
        fireEvent.change(screen.getByRole('textbox'), { target: { value: '# Changed' } });
        fireEvent.click(screen.getByRole('button', { name: 'Сохранить' }));
        await waitFor(() => expect(fixture.put).toHaveBeenCalledTimes(1));
        expect(fixture.put.mock.calls[0][1]).toEqual({ content: '# Changed', editToken: 'token' });
        await waitFor(() => expect(screen.queryByRole('textbox')).toBeNull());
        expect(screen.getByRole('heading', { name: 'Changed' })).toBeVisible();
    });
    it('предпросмотр не сбрасывает несохранённый исходник', async () => {
        page();
        fireEvent.click(await screen.findByRole('button', { name: 'Редактировать' }));
        fireEvent.change(screen.getByRole('textbox'), { target: { value: '# Unsaved' } });
        fireEvent.click(screen.getByRole('button', { name: 'Показать предпросмотр' }));
        expect(screen.getByRole('heading', { name: 'Unsaved' })).toBeVisible();
        fireEvent.click(screen.getByRole('button', { name: 'Скрыть предпросмотр' }));
        expect(screen.getByRole('textbox')).toHaveValue('# Unsaved');
        expect(fixture.put).not.toHaveBeenCalled();
    });
    it('публикация открывается только для чтения', async () => {
        fixture.doc = { ...fixture.doc, readOnly: true, editToken: null as never };
        page('?versionId=published');
        expect(await screen.findByRole('heading', { name: 'Test' })).toBeVisible();
        expect(screen.queryByRole('textbox')).toBeNull();
        expect(screen.queryByRole('button', { name: 'Сохранить' })).toBeNull();
    });
    it('номер опубликованной версии передаётся серверу без перехода в draft', async () => {
        fixture.doc = { ...fixture.doc, versionId: 'published', readOnly: true, editToken: null as never };
        page('?version=1.0.0');
        expect(await screen.findByRole('heading', { name: 'Test' })).toBeVisible();
        expect(screen.queryByRole('textbox')).toBeNull();
        expect(screen.queryByRole('button', { name: 'Сохранить' })).toBeNull();
        expect(fixture.get.mock.calls[0][1].params).toEqual({ version: '1.0.0' });
    });
    it('неопределённое создание повторяется прежним запросом, прежде чем открыть просмотр', async () => {
        fixture.get.mockRejectedValue({ response: { status: 404, data: { code: 'DOCUMENT_NOT_FOUND' } } });
        fixture.post
            .mockRejectedValueOnce(new Error('connection lost'))
            .mockResolvedValue({ data: fixture.doc, status: 201 });
        page();
        fireEvent.click(await screen.findByRole('button', { name: 'Добавить DESIGN.md' }));
        fireEvent.click(await screen.findByRole('button', { name: 'Повторить прежний запрос' }));
        expect(await screen.findByRole('heading', { name: 'Test' })).toBeVisible();
        expect(fixture.post.mock.calls[0]).toEqual(fixture.post.mock.calls[1]);
    });
    it.each([true, false])('архивный проект запрещает изменение, наличие файла=%s', async (exists) => {
        fixture.status = 'archived';
        if (!exists) fixture.get.mockRejectedValue({ response: { status: 404, data: { code: 'DOCUMENT_NOT_FOUND' } } });
        page();
        if (exists) expect(await screen.findByRole('heading', { name: 'Test' })).toBeVisible();
        else expect(await screen.findByRole('heading', { name: 'Документация дизайн-системы' })).toBeVisible();
        expect(screen.queryByRole('textbox')).toBeNull();
        expect(screen.queryByRole('button', { name: 'Сохранить' })).toBeNull();
        expect(screen.queryByRole('button', { name: 'Добавить DESIGN.md' })).toBeNull();
    });
    it('несуществующая версия показывает ошибку без предложения создать файл', async () => {
        fixture.get.mockRejectedValue({ response: { status: 404, data: { error: 'not_found' } } });
        page('?version=99.0.0');
        expect(await screen.findByRole('alert')).toBeVisible();
        expect(screen.queryByRole('button', { name: 'Добавить DESIGN.md' })).toBeNull();
        expect(screen.queryByRole('heading', { name: 'Документация дизайн-системы' })).toBeNull();
    });
    it('читатель не получает редактирование', async () => {
        fixture.role = 'viewer';
        page();
        expect(await screen.findByRole('heading', { name: 'Test' })).toBeVisible();
        expect(screen.queryByRole('textbox')).toBeNull();
        expect(screen.getByText('Только чтение')).toBeVisible();
    });
});

it('повтор загрузки после DRAFT_STALE позволяет добавить файл в актуальный черновик', async () => {
    fixture.get.mockRejectedValue({ response: { status: 404, data: { code: 'DOCUMENT_NOT_FOUND' } } });
    fixture.post
        .mockRejectedValueOnce({ response: { status: 409, data: { code: 'DRAFT_STALE', draftId: 'new-draft' } } })
        .mockResolvedValue({ data: { ...fixture.doc, versionId: 'new-draft' }, status: 201 });
    page();
    fireEvent.click(await screen.findByRole('button', { name: 'Добавить DESIGN.md' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Повторить загрузку' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Добавить DESIGN.md' }));
    expect(await screen.findByRole('heading', { name: 'Test' })).toBeVisible();
    expect(fixture.post.mock.calls[0][1]).toEqual({ expectedDraftId: 'draft' });
    expect(fixture.post.mock.calls[1][1]).toEqual({ expectedDraftId: 'new-draft' });
    expect(fixture.post.mock.calls[0][2]).not.toEqual(fixture.post.mock.calls[1][2]);
});

it('отмена редактирования возвращает подтверждённый текст без PUT', async () => {
    page();
    fireEvent.click(await screen.findByRole('button', { name: 'Редактировать' }));
    fireEvent.change(screen.getByRole('textbox'), { target: { value: '# Unsaved' } });
    fireEvent.click(screen.getByRole('button', { name: 'Отменить', exact: true }));
    expect(await screen.findByRole('heading', { name: 'Test' })).toBeVisible();
    expect(screen.queryByRole('textbox')).toBeNull();
    expect(fixture.put).not.toHaveBeenCalled();
});
