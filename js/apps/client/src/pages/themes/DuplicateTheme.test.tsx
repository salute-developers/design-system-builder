import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';

import { ApiError, designSystemsApi, projectsApi, type ProjectDto } from '../../api';
import { themesApi } from '../../modules/themes/data/themesApi';
import type { ThemeTenant } from '../../modules/themes/domain/theme';
import { resetQueryCache } from '../../shared/data/useLoad';
import { CreateThemePage } from './CreateThemePage';
import { DuplicateThemeDialog } from './DuplicateThemeDialog';

const theme = (
    id: string,
    name: string,
    profile: ThemeTenant['colorConfig']['profile'] = 'malachite',
): ThemeTenant => ({
    id,
    designSystemId: 'ds-1',
    name,
    editRevision: 0,
    colorConfig: { profile },
    preview: {
        accentLight: '#107F8C',
        onAccentLight: '#FFFFFF',
        surfaceLight: '#FFFFFF',
        accentDark: '#19B9A5',
        surfaceDark: '#111111',
    },
});

const project = (role: ProjectDto['effectiveRole']): ProjectDto => ({
    id: 'project-1',
    name: 'Platform',
    status: 'active',
    ownerUserId: 'owner-1',
    effectiveRole: role,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
});

const Location = () => {
    const location = useLocation();
    return <output data-testid="location">{location.pathname}</output>;
};

const renderAt = (path: string, element: React.ReactNode) =>
    render(
        <MemoryRouter initialEntries={[path]}>
            <Routes>
                <Route path="/projects/:projectId/design-systems/:designSystemId/themes/new" element={element} />
                <Route path="/projects/:projectId/design-systems/:designSystemId" element={element} />
                <Route path="*" element={<Location />} />
            </Routes>
        </MemoryRouter>,
    );

beforeEach(() => {
    vi.restoreAllMocks();
    resetQueryCache();
    vi.spyOn(projectsApi, 'get').mockResolvedValue(project('editor'));
    vi.spyOn(designSystemsApi, 'get').mockResolvedValue({
        id: 'ds-1',
        projectId: 'project-1',
        name: 'System',
        tenantCount: 2,
        themePreviews: [],
    });
});
afterEach(cleanup);

describe('дублирование темы', () => {
    it('окно копирования после создания открывает копию', async () => {
        const duplicate = vi.spyOn(themesApi, 'duplicate').mockResolvedValue(theme('copy-1', 'Malachite копия'));
        renderAt(
            '/projects/project-1/design-systems/ds-1',
            <DuplicateThemeDialog projectId="project-1" theme={theme('theme-1', 'Malachite')} onClose={vi.fn()} />,
        );

        const dialog = screen.getByRole('dialog', { name: 'Дублировать тему Malachite' });
        const name = within(dialog).getByLabelText('Название копии');
        expect(name).toHaveValue('Malachite копия');
        fireEvent.change(name, { target: { value: '  Malachite   Promo ' } });
        fireEvent.click(within(dialog).getByRole('button', { name: 'Дублировать' }));

        await waitFor(() => expect(duplicate).toHaveBeenCalledWith('project-1', 'ds-1', 'theme-1', 'Malachite Promo'));
        expect(await screen.findByTestId('location')).toHaveTextContent(
            '/projects/project-1/design-systems/ds-1/themes/copy-1/colors',
        );
    });

    it('окно показывает конфликт названия и остаётся открытым', async () => {
        vi.spyOn(themesApi, 'duplicate').mockRejectedValue(new ApiError(409, 'TENANT_NAME_CONFLICT'));
        renderAt(
            '/projects/project-1/design-systems/ds-1',
            <DuplicateThemeDialog projectId="project-1" theme={theme('theme-1', 'Malachite')} onClose={vi.fn()} />,
        );
        fireEvent.click(screen.getByRole('button', { name: 'Дублировать' }));

        expect(await screen.findByRole('alert')).toHaveTextContent('Theme с таким названием уже существует.');
        expect(screen.getByRole('dialog')).toBeInTheDocument();
    });

    it('окно не отправляет название длиннее 80 символов', async () => {
        const duplicate = vi.spyOn(themesApi, 'duplicate');
        renderAt(
            '/projects/project-1/design-systems/ds-1',
            <DuplicateThemeDialog projectId="project-1" theme={theme('theme-1', 'M'.repeat(76))} onClose={vi.fn()} />,
        );
        fireEvent.click(screen.getByRole('button', { name: 'Дублировать' }));

        expect(await screen.findByRole('alert')).toHaveTextContent('Название Theme должно быть не длиннее 80 символов.');
        expect(duplicate).not.toHaveBeenCalled();
    });

    it('форма создания при ошибке загрузки тем не уходит молча в профиль', async () => {
        const list = vi
            .spyOn(themesApi, 'list')
            .mockRejectedValueOnce(new Error('network'))
            .mockResolvedValue([theme('theme-1', 'Malachite')]);
        const view = renderAt('/projects/project-1/design-systems/ds-1/themes/new?from=theme-1', <CreateThemePage />);

        expect(await screen.findByText(/Не удалось загрузить темы дизайн-системы/)).toBeInTheDocument();
        expect(screen.getByRole('link', { name: 'Отмена' })).toHaveAttribute(
            'href',
            '/projects/project-1/design-systems/ds-1/themes/theme-1/colors',
        );
        expect(screen.queryByText('Документация')).not.toBeInTheDocument();
        expect(screen.queryByText('Стартовая палитра')).not.toBeInTheDocument();
        fireEvent.change(screen.getByPlaceholderText('Например, Light Theme'), { target: { value: 'New' } });
        expect(view.container.querySelector('.create-theme-footer button')).toBeDisabled();

        fireEvent.click(screen.getByRole('button', { name: 'Повторить' }));
        expect(await screen.findByRole('radiogroup', { name: 'Исходная тема' })).toBeInTheDocument();
        expect(list).toHaveBeenCalledTimes(2);
    });

    it('до загрузки тем скрывает ссылки первой темы и сохраняет адрес возврата', async () => {
        vi.spyOn(projectsApi, 'get').mockResolvedValue(project('owner'));
        vi.spyOn(themesApi, 'list').mockReturnValue(new Promise(() => {}));
        renderAt('/projects/project-1/design-systems/ds-1/themes/new?from=theme-3', <CreateThemePage />);
        await screen.findByText('Загружаем темы дизайн-системы…');
        expect(screen.queryByText('Документация')).not.toBeInTheDocument();
        expect(screen.queryByText('Настройки')).not.toBeInTheDocument();
        expect(screen.getByRole('link', { name: 'Отмена' })).toHaveAttribute(
            'href', '/projects/project-1/design-systems/ds-1/themes/theme-3/colors',
        );
    });

    it('скрывает ссылки и блокирует профиль при обновлении пустого кеша', async () => {
        const now = vi.spyOn(Date, 'now').mockReturnValue(100_000);
        let resolve!: (value: ThemeTenant[]) => void;
        const pending = new Promise<ThemeTenant[]>((done) => { resolve = done; });
        vi.spyOn(themesApi, 'list').mockResolvedValueOnce([]).mockReturnValueOnce(pending);
        const view = renderAt('/projects/project-1/design-systems/ds-1/themes/new', <CreateThemePage />);
        await screen.findByText('Документация');
        fireEvent.change(screen.getByPlaceholderText('Например, Light Theme'), { target: { value: 'New' } });
        const submit = view.container.querySelector('.create-theme-footer button');
        expect(submit).toBeEnabled();
        now.mockReturnValue(131_000);
        await act(async () => window.dispatchEvent(new Event('focus')));
        now.mockRestore();
        expect(screen.queryByText('Документация')).not.toBeInTheDocument();
        expect(submit).toBeDisabled();
        await act(async () => resolve([theme('one', 'First')]));
        expect(await screen.findByRole('radio', { name: /First/ })).toBeVisible();
        expect(submit).toBeEnabled();
        expect(screen.queryByText('Документация')).not.toBeInTheDocument();
    });

    it('отмена возвращает в исходную тему даже после выбора другой для копирования', async () => {
        vi.spyOn(themesApi, 'list').mockResolvedValue([theme('one', 'First'), theme('two', 'Second')]);
        renderAt('/projects/project-1/design-systems/ds-1/themes/new?from=two', <CreateThemePage />);
        fireEvent.click(await screen.findByRole('radio', { name: /First/ }));
        fireEvent.click(screen.getByRole('link', { name: 'Отмена' }));
        expect(screen.getByTestId('location')).toHaveTextContent('/projects/project-1/design-systems/ds-1/themes/two/colors');
    });

    it('при удалённой исходной теме отмена возвращает к доступной ДС', async () => {
        vi.spyOn(themesApi, 'list').mockResolvedValue([theme('one', 'First')]);
        renderAt('/projects/project-1/design-systems/ds-1/themes/new?from=deleted', <CreateThemePage />);
        await screen.findByRole('radio', { name: /First/ });
        expect(screen.getByRole('link', { name: 'Отмена' })).toHaveAttribute('href', '/projects/project-1/design-systems/ds-1');
    });

    it('при существующих темах форма создаёт только копию с исходной темой из адреса', async () => {
        vi.spyOn(themesApi, 'list').mockResolvedValue([
            theme('theme-1', 'Malachite'),
            theme('theme-2', 'Sber', 'sber'),
        ]);
        const duplicate = vi.spyOn(themesApi, 'duplicate').mockResolvedValue(theme('copy-1', 'Sber Promo'));
        const create = vi.spyOn(designSystemsApi, 'createTenant');
        renderAt('/projects/project-1/design-systems/ds-1/themes/new?from=theme-2', <CreateThemePage />);

        const sources = await screen.findByRole('radiogroup', { name: 'Исходная тема' });
        expect(within(sources).getByRole('radio', { name: /Sber/ })).toHaveAttribute('aria-checked', 'true');
        expect(screen.queryByRole('button', { name: 'Из профиля' })).not.toBeInTheDocument();
        expect(screen.queryByText('Стартовая палитра')).not.toBeInTheDocument();

        fireEvent.change(screen.getByPlaceholderText('Например, Light Theme'), { target: { value: 'Sber Promo' } });
        fireEvent.click(screen.getByRole('button', { name: 'Создать копию и открыть' }));

        await waitFor(() => expect(duplicate).toHaveBeenCalledWith('project-1', 'ds-1', 'theme-2', 'Sber Promo'));
        expect(create).not.toHaveBeenCalled();
        expect(await screen.findByTestId('location')).toHaveTextContent('/themes/copy-1/colors');
    });

    it('превью формы по умолчанию в режиме Dark', async () => {
        vi.spyOn(themesApi, 'list').mockResolvedValue([theme('theme-1', 'Malachite')]);
        const view = renderAt('/projects/project-1/design-systems/ds-1/themes/new', <CreateThemePage />);

        await screen.findByRole('radiogroup', { name: 'Исходная тема' });
        expect(view.container.querySelector('.create-theme-preview')).toHaveClass('is-dark');
        const mode = screen.getByRole('group', { name: 'Режим превью' });
        expect(within(mode).getByRole('button', { name: 'Dark' })).toHaveClass('is-active');
    });

    it('в дизайн-системе без тем форма открывается сразу с профилями', async () => {
        vi.spyOn(themesApi, 'list').mockResolvedValue([]);
        renderAt('/projects/project-1/design-systems/ds-1/themes/new', <CreateThemePage />);

        expect(await screen.findByText('Стартовая палитра')).toBeInTheDocument();
        expect(screen.getByText('Документация')).toBeInTheDocument();
        expect(screen.queryByRole('radiogroup', { name: 'Исходная тема' })).not.toBeInTheDocument();
    });
});
