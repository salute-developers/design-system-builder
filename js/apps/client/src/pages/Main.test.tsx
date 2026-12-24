import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { Suspense, useState } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter, Route, Routes, useOutletContext, useNavigate } from 'react-router-dom';

const SectionProbe = () => {
    const { sectionPending } = useOutletContext<{ sectionPending: boolean }>();
    return <div data-testid="colors-section" data-pending={String(sectionPending)} />;
};

const { hookState, reload, loadComponent, mainUtils, retryAutosave, themeLoadContext } = vi.hoisted(() => ({
    hookState: {
        loading: false,
        readOnly: false,
        components: [] as unknown[],
        hasComponents: false,
        hasComposeComponents: false,
        autosaveStatus: 'saved' as 'saved' | 'saving' | 'error',
        sectionLoading: false,
        componentLoading: false,
        compatibilityCount: 0,
    },
    themeLoadContext: vi.fn(),
    reload: vi.fn(),
    loadComponent: vi.fn(),
    retryAutosave: vi.fn(),
    mainUtils: { designSystemSave: vi.fn() },
}));
vi.mock('./Main.utils', async (importOriginal) => ({
    ...(await importOriginal<typeof import('./Main.utils')>()),
    designSystemSave: mainUtils.designSystemSave,
}));
vi.mock('../hooks', () => ({
    useForceRerender: () => [null, vi.fn()],
    useDesignSystem: (context: unknown) => {
        themeLoadContext(context);
        return {
            designSystem: hookState.loading
                ? null
                : {
                      getName: () => 'System',
                      getVersion: () => '0.1.0',
                      getComponentsData: () => [],
                      getParameters: () => ({
                          projectName: 'Platform',
                          packagesName: 'System',
                          accentColor: 'blue',
                          darkFillSaturation: 500,
                          readOnly: hookState.readOnly,
                      }),
                  },
            theme: hookState.loading ? null : { getName: () => 'Brand' },
            components: hookState.loading ? null : hookState.components,
            composeComponents: [],
            hasComposeComponents: hookState.hasComposeComponents,
            hasConfiguredComponents: hookState.hasComponents,
            incompleteTokenIds: [],
            loadError: null,
            autosaveStatus: hookState.autosaveStatus,
            retryAutosave,
            lastSavedAt: 1_000,
            reload,
            loadComponent,
            sectionLoading: hookState.sectionLoading,
            componentLoading: hookState.componentLoading,
        };
    },
}));

vi.mock('../hooks/useCoreCompatibility', () => ({
    useCoreCompatibility: () => ({ report: { blockingCount: hookState.compatibilityCount } }),
}));

vi.mock('../features/versionJournal/useJournal', () => ({
    useJournal: () => ({ actions: [], loading: false, error: undefined, reload: vi.fn() }),
    useReloadAfterAutosave: vi.fn(),
}));
vi.mock('../features/versionJournal/useJournalSummary', () => ({
    useJournalSummary: () => ({ total: 0, error: undefined, reload: vi.fn() }),
}));
vi.mock('../components/EditorVersionSelect', () => ({
    EditorVersionSelect: () => <span>Выбор версии</span>,
}));

import { http } from '../api/http';
import { Main } from './Main';
import { authService } from '../api/authService';
import { themesApi } from '../modules/themes/data/themesApi';
import { resetQueryCache } from '../shared/data/useLoad';
import { setActiveDraftContext } from '../utils';
import { clearDsReadBoundaries, rememberDsReadBoundary } from '../api/dsReadBoundary';

// Ключ черновика выбранного tenant: так его строит редактор темы при активном контексте.
const DRAFT_KEY = 'ds_draft:project-1:ds-1:theme-1';

const editor = () => (
    <MemoryRouter initialEntries={['/projects/project-1/design-systems/ds-1/themes/theme-1/colors']}>
        <Routes>
            <Route path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId" element={<Main />}>
                <Route path="colors" element={<div />} />
            </Route>
        </Routes>
    </MemoryRouter>
);
const renderEditor = () => render(editor());

beforeEach(() => {
    vi.spyOn(authService, 'isAuthenticated').mockReturnValue(true);
    clearDsReadBoundaries();
    hookState.compatibilityCount = 0;
    setActiveDraftContext({ projectId: 'project-1', designSystemId: 'ds-1', tenantId: 'theme-1' });
});

afterEach(() => {
    setActiveDraftContext(null);
    hookState.loading = false;
    hookState.readOnly = false;
    clearDsReadBoundaries();
    hookState.components = [];
    hookState.hasComponents = false;
    hookState.hasComposeComponents = false;
    hookState.autosaveStatus = 'saved';
    hookState.sectionLoading = false;
    hookState.componentLoading = false;
    localStorage.clear();
    vi.clearAllMocks();
    cleanup();
    vi.unstubAllEnvs();
    vi.restoreAllMocks();
});

describe('Theme editor shell', () => {
    it('прогревает один iframe во время загрузки редактора и сохраняет его до смены версии', async () => {
        hookState.loading = true;
        vi.stubEnv('VITE_COMPONENT_EDITOR_ENABLED', 'true');
        vi.stubEnv('VITE_COMPOSE_PREVIEW_PLUGIN_URL', 'https://plugin.example/');
        vi.spyOn(WebAssembly, 'validate').mockReturnValue(true);
        const path = '/projects/project-1/design-systems/ds-1/themes/theme-1';
        const Navigation = () => {
            const navigate = useNavigate();
            return (
                <>
                    <button onClick={() => navigate(path + '/components/compose-Accordion')}>Открыть Accordion</button>
                    <button onClick={() => navigate(path + '/components/compose-Accordion?versionId=b')}>
                        Версия B
                    </button>
                </>
            );
        };
        render(
            <MemoryRouter initialEntries={[path + '/colors']}>
                <Navigation />
                <Routes>
                    <Route
                        path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                        element={<Main />}
                    >
                        <Route path="colors" element={<SectionProbe />} />
                        <Route path="components/:componentName" element={<div />} />
                    </Route>
                </Routes>
            </MemoryRouter>,
        );
        expect(screen.queryByTitle('Compose component preview')).toBeNull();
        act(() =>
            rememberDsReadBoundary('/api/projects/project-1/design-systems/ds-1', {
                designSystemId: 'ds-1',
                accessMode: 'public',
                version: '1.2.3',
                versionId: 'a',
            }),
        );
        const frame = screen.getByTitle('Compose component preview');
        expect(screen.getByTestId('colors-section')).toHaveAttribute('data-pending', 'true');
        fireEvent.click(screen.getByText('Открыть Accordion'));
        expect(screen.getByTitle('Compose component preview')).toBe(frame);
        fireEvent.click(screen.getByText('Версия B'));
        expect(screen.getByTitle('Compose component preview')).not.toBe(frame);
    });

    it.each(['', '?version=1.2.3'])('прогревает разрешённую публикацию до конца загрузки темы (%s)', async (search) => {
        hookState.loading = true;
        vi.stubEnv('VITE_COMPONENT_EDITOR_ENABLED', 'true');
        vi.spyOn(WebAssembly, 'validate').mockReturnValue(true);
        const get = vi.spyOn(http, 'get').mockResolvedValue({ data: { pluginUrl: 'https://plugin.example/' } });
        const path = '/projects/project-1/design-systems/ds-1/themes/theme-1/colors';
        const Navigation = () => {
            const navigate = useNavigate();
            return (
                <>
                    <button onClick={() => navigate(path.replace('theme-1', 'theme-2') + search)}>Другая тема</button>
                    <button onClick={() => navigate(path + '?versionId=publication')}>По UUID</button>
                    <button onClick={() => navigate(-1)}>Назад</button>
                </>
            );
        };
        rememberDsReadBoundary('/api/projects/project-1/design-systems/ds-1', {
            designSystemId: 'ds-1',
            versionId: 'previous',
            version: '1.0.0',
            accessMode: 'public',
        });
        render(
            <MemoryRouter initialEntries={[path + search]}>
                <Navigation />
                <Routes>
                    <Route
                        path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                        element={<Main />}
                    >
                        <Route path="colors" element={<SectionProbe />} />
                    </Route>
                </Routes>
            </MemoryRouter>,
        );
        const requests = () => get.mock.calls.filter(([url]) => url.endsWith('/preview/compose'));
        expect(requests()).toHaveLength(0);
        const root = '/api/projects/project-1/design-systems/ds-1';
        const publication = {
            designSystemId: 'ds-1',
            versionId: 'publication',
            version: '1.2.3',
            accessMode: 'public' as const,
        };
        act(() => rememberDsReadBoundary(root, publication, Boolean(search)));
        const frame = await screen.findByTitle('Compose component preview');
        expect(requests()).toHaveLength(1);
        expect(requests()[0][1]?.params).toEqual({ versionId: 'publication' });
        expect(screen.getByTestId('colors-section')).toHaveAttribute('data-pending', 'true');
        fireEvent.click(screen.getByText('Другая тема'));
        expect(screen.getByTitle('Compose component preview')).toBe(frame);
        act(() => rememberDsReadBoundary(root, { ...publication }, Boolean(search)));
        expect(screen.getByTitle('Compose component preview')).toBe(frame);
        fireEvent.click(screen.getByText('По UUID'));
        act(() => rememberDsReadBoundary(root, publication, true));
        fireEvent.click(screen.getByText('Назад'));
        expect(requests()).toHaveLength(1);
        expect(screen.getByTitle('Compose component preview')).toBe(frame);
    });

    it.each([
        { components: 'empty', hasCompose: false },
        { components: 'web', hasCompose: false },
        { components: 'mixed', hasCompose: true },
    ])(
        'при входе через токены сохраняет прогрев только для ДС с Compose ($components)',
        async ({ components, hasCompose }) => {
            hookState.hasComponents = components !== 'empty';
            hookState.hasComposeComponents = hasCompose;
            hookState.loading = true;
            vi.stubEnv('VITE_COMPONENT_EDITOR_ENABLED', 'true');
            vi.spyOn(WebAssembly, 'validate').mockReturnValue(true);
            const get = vi.spyOn(http, 'get').mockResolvedValue({ data: { pluginUrl: 'https://plugin.example/' } });
            const view = renderEditor();
            act(() =>
                rememberDsReadBoundary('/api/projects/project-1/design-systems/ds-1', { designSystemId: 'ds-1' }),
            );
            const frame = await screen.findByTitle('Compose component preview');
            hookState.loading = false;
            view.rerender(editor());
            expect(screen.queryByTitle('Compose component preview')).toBe(hasCompose ? frame : null);
            fireEvent.focus(window);
            expect(get.mock.calls.filter(([url]) => url.endsWith('/preview/compose'))).toHaveLength(hasCompose ? 2 : 1);
        },
    );

    it.each([true, false])('без доступного плагина оставляет раздел токенов доступным (Wasm %s)', async (supported) => {
        vi.stubEnv('VITE_COMPONENT_EDITOR_ENABLED', 'true');
        hookState.hasComponents = true;
        hookState.hasComposeComponents = true;
        vi.spyOn(WebAssembly, 'validate').mockReturnValue(supported);
        const get = vi.spyOn(http, 'get').mockRejectedValue({ isAxiosError: true, response: { status: 404 } });
        renderEditor();
        act(() =>
            rememberDsReadBoundary('/api/projects/project-1/design-systems/ds-1', {
                designSystemId: 'ds-1',
                version: 'draft',
                accessMode: 'project',
            }),
        );
        await act(async () => undefined);
        expect(get.mock.calls.filter(([url]) => url.endsWith('/preview/compose'))).toHaveLength(supported ? 1 : 0);
        expect(screen.queryByTitle('Compose component preview')).toBeNull();
        expect(screen.getByRole('button', { name: 'Профиль' })).toBeVisible();
    });

    it('shows a login icon instead of account actions and theme settings for guests', () => {
        vi.mocked(authService.isAuthenticated).mockReturnValue(false);
        hookState.readOnly = true;
        renderEditor();
        expect(screen.getByRole('button', { name: 'Войти' })).toBeInTheDocument();
        expect(screen.queryByRole('button', { name: 'Профиль' })).not.toBeInTheDocument();
        expect(screen.queryByRole('button', { name: 'Настройки темы' })).not.toBeInTheDocument();
        expect(screen.queryByRole('menuitem', { name: 'Выйти' })).not.toBeInTheDocument();
    });

    it('starts a new theme load for semver changes and return to draft', async () => {
        const path = '/projects/project-1/design-systems/ds-1/themes/theme-1/colors';
        const Navigation = () => {
            const navigate = useNavigate();
            return (
                <>
                    <button onClick={() => navigate(`${path}?version=2.0.0`)}>Publication B</button>
                    <button onClick={() => navigate(path)}>Draft</button>
                </>
            );
        };
        render(
            <MemoryRouter initialEntries={[`${path}?version=1.0.0`]}>
                <Navigation />
                <Routes>
                    <Route
                        path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                        element={<Main />}
                    >
                        <Route path="colors" element={<div />} />
                    </Route>
                </Routes>
            </MemoryRouter>,
        );
        const publicationA = themeLoadContext.mock.calls.at(-1)?.[0];
        fireEvent.click(screen.getByRole('button', { name: 'Publication B' }));
        const publicationB = themeLoadContext.mock.calls.at(-1)?.[0];
        expect(publicationB).not.toBe(publicationA);
        fireEvent.click(screen.getByRole('button', { name: 'Draft', exact: true }));
        const draft = themeLoadContext.mock.calls.at(-1)?.[0];
        expect(draft).not.toBe(publicationB);
        expect(draft).not.toBe(publicationA);
        expect(draft).toEqual({
            projectId: 'project-1',
            designSystemId: 'ds-1',
            tenantId: 'theme-1',
            versionId: undefined,
        });
    });

    it('hides journals and protected actions during public reading', () => {
        hookState.readOnly = true;
        rememberDsReadBoundary('/api/projects/project-1/design-systems/ds-1', {
            designSystemId: 'ds-1',
            accessMode: 'public',
            version: '0.1.0',
            versionId: 'published-1',
        });
        renderEditor();
        expect(screen.getAllByText('Только просмотр')).toHaveLength(1);
        expect(screen.getByText('Только просмотр')).toHaveClass('editor-readonly-badge');
        expect(screen.getByTestId('editor-nav-versions')).toBeEnabled();
        expect(screen.queryByTestId('editor-nav-changes')).not.toBeInTheDocument();
        expect(screen.queryByTestId('editor-nav-validation')).not.toBeInTheDocument();
        expect(screen.queryByRole('button', { name: /^Изменения/ })).not.toBeInTheDocument();
        expect(screen.queryByRole('button', { name: 'Настройки дизайн-системы' })).not.toBeInTheDocument();
        expect(screen.getByRole('button', { name: 'Тема Brand. Переключить тему' })).toBeEnabled();
    });

    it('does not retain the previous section while the next route is pending', async () => {
        let ready = false;
        let finish: () => void = () => undefined;
        const completion = new Promise<void>((resolve) => {
            finish = resolve;
        });
        const Settings = () => {
            if (!ready) throw completion;
            return <div>Новые настройки</div>;
        };
        render(
            <MemoryRouter initialEntries={['/projects/project-1/design-systems/ds-1/themes/theme-1/colors']}>
                <Suspense fallback={<div>Загрузка маршрута</div>}>
                    <Routes>
                        <Route
                            path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                            element={<Main />}
                        >
                            <Route
                                path="colors"
                                element={<div data-testid="previous-section">Старое содержимое</div>}
                            />
                            <Route path="settings" element={<Settings />} />
                        </Route>
                    </Routes>
                </Suspense>
            </MemoryRouter>,
        );
        const rail = screen.getByTestId('editor-rail');
        fireEvent.click(screen.getByRole('button', { name: 'Настройки дизайн-системы' }));
        expect(screen.queryByTestId('previous-section')).not.toBeInTheDocument();
        expect(screen.getByRole('status', { name: 'Открываем раздел' })).toBeInTheDocument();
        expect(screen.getByTestId('editor-rail')).toBe(rail);
        await act(async () => {
            ready = true;
            finish();
            await completion;
        });
        expect(screen.getByText('Новые настройки')).toBeInTheDocument();
        expect(screen.queryByRole('status', { name: 'Открываем раздел' })).not.toBeInTheDocument();
    });

    it.each([
        ['colors', 'Цветовые токены'],
        ['typography', 'Типографика'],
        ['shapes', 'Отступы, радиусы и тени'],
        ['components/Button', 'Компоненты'],
        ['changes', 'Журнал изменений'],
        ['versions', 'Версии'],
    ])('shows the section for %s and the theme switcher in the theme breadcrumb', (section, label) => {
        render(
            <MemoryRouter
                initialEntries={[
                    `/projects/project-1/design-systems/ds-1/themes/theme-1/${section}?versionId=published-1`,
                ]}
            >
                <Routes>
                    <Route
                        path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                        element={<Main />}
                    >
                        <Route path="*" element={<div />} />
                    </Route>
                </Routes>
            </MemoryRouter>,
        );
        const breadcrumbs = screen.getByRole('navigation', { name: 'Навигация темы' });
        expect(breadcrumbs.querySelector('[aria-current="page"]')).toHaveTextContent(label);
        expect(within(breadcrumbs).getByRole('link', { name: 'System' })).toHaveAttribute(
            'href',
            '/projects/project-1/design-systems/ds-1?versionId=published-1',
        );
        // Крошка темы — переключатель тем: версию и раздел сохраняет переход (см. ThemeSwitcher.test.tsx).
        expect(within(breadcrumbs).getByRole('button', { name: 'Тема Brand. Переключить тему' })).toHaveAttribute(
            'aria-haspopup',
            'listbox',
        );
    });

    it('uses breadcrumbs for hierarchy, opens Theme settings, and omits the obsolete overview action', () => {
        const view = render(
            <MemoryRouter initialEntries={['/projects/project-1/design-systems/ds-1/themes/theme-1/colors']}>
                <Routes>
                    <Route
                        path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                        element={<Main />}
                    >
                        <Route path="colors" element={<div>Цветовые токены</div>} />
                        <Route path="settings" element={<div>Параметры темы</div>} />
                    </Route>
                </Routes>
            </MemoryRouter>,
        );

        const breadcrumbs = screen.getByRole('navigation', { name: 'Навигация темы' });
        expect(screen.getByTestId('editor-rail')).toHaveClass('builder-icon-sidebar');
        expect(screen.getByRole('button', { name: 'Изменения' })).not.toHaveTextContent('0');
        expect(screen.getByRole('button', { name: 'Изменения' })).not.toHaveTextContent('·');
        expect(breadcrumbs.closest('header')).toHaveClass('builder-hierarchy-bar');
        expect(breadcrumbs.textContent).toBe('Platform/System/Brand/Цветовые токены');
        expect(screen.getByRole('button', { name: 'Назад' })).toBeInTheDocument();
        expect(screen.getByRole('button', { name: 'Вперёд' })).toBeInTheDocument();
        expect(breadcrumbs.querySelector('a[href="/projects/project-1"]')).toHaveTextContent('Platform');
        expect(breadcrumbs.querySelector('a[href="/projects/project-1/design-systems/ds-1"]')).toHaveTextContent(
            'System',
        );
        expect(screen.getByRole('button', { name: 'Настройки дизайн-системы' })).toHaveClass('builder-rail-button');
        expect(screen.getByTestId('editor-nav-colors')).toBeInTheDocument();
        const icons = screen.getByRole('button', { name: 'Иконки' });
        expect(icons).toHaveAttribute('title', 'Иконки');
        expect(icons.querySelector('svg')).toHaveAttribute('aria-hidden', 'true');
        expect(view.container.querySelector('[data-testid="editor-nav-overview"]')).not.toBeInTheDocument();
        expect(screen.getAllByText('Цветовые токены').length).toBeGreaterThan(0);
        const rail = screen.getByTestId('editor-rail');
        fireEvent.click(screen.getByRole('button', { name: 'Настройки дизайн-системы' }));
        expect(screen.getByTestId('editor-rail')).toBe(rail);
        expect(breadcrumbs.textContent).toBe('Platform/System/Brand/Настройки дизайн-системы');
        expect(screen.getByText('Параметры темы')).toBeInTheDocument();
    });

    it('shows one centered loading indicator instead of the header spinner while the Theme loads', () => {
        hookState.loading = true;
        render(
            <MemoryRouter initialEntries={['/projects/project-1/design-systems/ds-1/themes/theme-1/changes']}>
                <Routes>
                    <Route
                        path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                        element={<Main />}
                    >
                        <Route path="changes" element={<div />} />
                    </Route>
                </Routes>
            </MemoryRouter>,
        );

        // Один индикатор по центру холста; в шапке спиннера нет (ревью QA, PR #101).
        const loading = screen.getByRole('status');
        expect(loading).toHaveAccessibleName('Загружаем тему…');
        expect(loading.closest('header')).toBeNull();
        expect(screen.queryByRole('navigation', { name: 'Навигация темы' })).not.toBeInTheDocument();
        expect(screen.queryByText(/Загружаем Theme/)).not.toBeInTheDocument();
        expect(screen.getByRole('button', { name: 'Настройки дизайн-системы' })).toBeInTheDocument();
    });

    it.each(['colors', 'palette'])(
        'раздел %s сам показывает загрузку темы: оболочка рендерит раздел вместо общего индикатора',
        (section) => {
            hookState.loading = true;
            render(
                <MemoryRouter initialEntries={[`/projects/project-1/design-systems/ds-1/themes/theme-1/${section}`]}>
                    <Routes>
                        <Route
                            path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                            element={<Main />}
                        >
                            <Route path={section} element={<SectionProbe />} />
                        </Route>
                    </Routes>
                </MemoryRouter>,
            );

            // Раздел получает признак загрузки: тема в контексте — ещё оболочка без токенов и палитры.
            expect(screen.getByTestId('colors-section')).toHaveAttribute('data-pending', 'true');
            expect(screen.queryByRole('status', { name: 'Загружаем тему…' })).not.toBeInTheDocument();
        },
    );

    it('не показывает ручное сохранение даже при наличии прежнего локального черновика', () => {
        localStorage.setItem(DRAFT_KEY, '{}');
        renderEditor();
        expect(screen.queryByText('Сохранить')).not.toBeInTheDocument();
        expect(screen.queryByText('Опубликовать')).not.toBeInTheDocument();
        expect(mainUtils.designSystemSave).not.toHaveBeenCalled();
    });

    it('показывает состояние серверного сохранения вместо ручной кнопки', () => {
        hookState.autosaveStatus = 'saving';
        renderEditor();
        expect(screen.getByRole('status', { name: /Сохраняется/ })).toBeInTheDocument();
        expect(screen.queryByText('Сохранить')).not.toBeInTheDocument();
    });

    it('не очищает изменившийся локальный черновик при смене статуса серверной очереди', () => {
        localStorage.setItem(DRAFT_KEY, '{}');
        hookState.autosaveStatus = 'saving';
        const view = renderEditor();
        localStorage.setItem(DRAFT_KEY, '{"edited":true}');
        hookState.autosaveStatus = 'saved';
        view.rerender(
            <MemoryRouter>
                <Main />
            </MemoryRouter>,
        );
        expect(localStorage.getItem(DRAFT_KEY)).toBe('{"edited":true}');
        expect(mainUtils.designSystemSave).not.toHaveBeenCalled();
    });

    it('не очищает черновик соседней темы при отображении подтверждённого сохранения', () => {
        const other = 'ds_draft:project-1:ds-1:theme-2';
        localStorage.setItem(DRAFT_KEY, '{"a":1}');
        localStorage.setItem(other, '{"b":1}');
        renderEditor();
        expect(localStorage.getItem(DRAFT_KEY)).toBe('{"a":1}');
        expect(localStorage.getItem(other)).toBe('{"b":1}');
        expect(reload).not.toHaveBeenCalled();
    });

    it('повторяет только серверную очередь при ошибке, не вызывает прежний общий способ сохранения', () => {
        hookState.autosaveStatus = 'error';
        renderEditor();
        fireEvent.click(screen.getByRole('button', { name: 'Повторить сохранение' }));
        expect(retryAutosave).toHaveBeenCalledOnce();
        expect(mainUtils.designSystemSave).not.toHaveBeenCalled();
    });

    it('показывает время успешного сохранения в подсказке, без перезагрузки редактора', () => {
        renderEditor();
        fireEvent.mouseEnter(screen.getByRole('status', { name: /Последнее сохранение/ }));
        expect(screen.getByRole('tooltip')).toHaveTextContent('Последнее сохранение');
        expect(reload).not.toHaveBeenCalled();
    });

    describe('component editor section', () => {
        const shell = () => (
            <MemoryRouter initialEntries={['/projects/project-1/design-systems/ds-1/themes/theme-1/colors']}>
                <Routes>
                    <Route
                        path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                        element={<Main />}
                    >
                        <Route path="colors" element={<div>Цветовые токены</div>} />
                    </Route>
                </Routes>
            </MemoryRouter>
        );
        const renderShell = () => render(shell());

        it('offers the section when it is enabled and the design system has components', () => {
            vi.stubEnv('VITE_COMPONENT_EDITOR_ENABLED', 'true');
            hookState.hasComponents = true;
            hookState.components = [];

            renderShell();

            expect(screen.getByTestId('editor-nav-components')).toBeInTheDocument();
        });

        it('offers the section while the theme is loading and hides it when the design system has no components', () => {
            vi.stubEnv('VITE_COMPONENT_EDITOR_ENABLED', 'true');
            hookState.loading = true;

            const { rerender } = renderShell();

            expect(screen.getByTestId('editor-nav-components')).toBeInTheDocument();

            hookState.loading = false;
            rerender(shell());

            expect(screen.queryByTestId('editor-nav-components')).not.toBeInTheDocument();
        });

        it('hides the section when it is disabled, even if the design system has components', () => {
            vi.stubEnv('VITE_COMPONENT_EDITOR_ENABLED', 'false');
            hookState.components = [{}];

            renderShell();

            expect(screen.queryByTestId('editor-nav-components')).not.toBeInTheDocument();
        });
    });

    it('передаёт разделу компонентов перечитывание компонента', () => {
        hookState.hasComponents = true;
        let received: unknown;
        const ComponentsPage = () => {
            received = useOutletContext<{ loadComponent?: unknown }>().loadComponent;
            return null;
        };
        render(
            <MemoryRouter initialEntries={['/projects/project-1/design-systems/ds-1/themes/theme-1/components/Button']}>
                <Routes>
                    <Route
                        path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                        element={<Main />}
                    >
                        <Route path="components/:componentName" element={<ComponentsPage />} />
                    </Route>
                </Routes>
            </MemoryRouter>,
        );

        expect(received).toBe(loadComponent);
    });

    it('при смене компонента не размонтирует страницу раздела и передаёт ей загрузку компонента', () => {
        hookState.hasComponents = true;
        let mounts = 0;
        const ComponentsPage = () => {
            const { componentLoading } = useOutletContext<{ componentLoading?: boolean }>();
            useState(() => {
                mounts += 1;
                return mounts;
            });
            return <div data-testid="components-page">{componentLoading ? 'загрузка компонента' : 'компонент'}</div>;
        };
        const tree = () => (
            <MemoryRouter initialEntries={['/projects/project-1/design-systems/ds-1/themes/theme-1/components/Button']}>
                <Routes>
                    <Route
                        path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                        element={<Main />}
                    >
                        <Route path="components/:componentName" element={<ComponentsPage />} />
                    </Route>
                </Routes>
            </MemoryRouter>
        );
        const { rerender } = render(tree());
        const page = screen.getByTestId('components-page');

        hookState.componentLoading = true;
        rerender(tree());

        expect(screen.getByTestId('components-page')).toBe(page);
        expect(page).toHaveTextContent('загрузка компонента');
        expect(screen.queryByRole('status', { name: 'Открываем раздел' })).not.toBeInTheDocument();
        expect(mounts).toBe(1);
    });

    it('при загрузке раздела компонентов показывает скелетон раздела вместо страницы и спиннера', () => {
        hookState.sectionLoading = true;
        render(
            <MemoryRouter initialEntries={['/projects/project-1/design-systems/ds-1/themes/theme-1/components/Button']}>
                <Routes>
                    <Route
                        path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                        element={<Main />}
                    >
                        <Route path="components/:componentName" element={<div data-testid="components-page" />} />
                    </Route>
                </Routes>
            </MemoryRouter>,
        );

        expect(screen.queryByTestId('components-page')).not.toBeInTheDocument();
        expect(screen.queryByRole('status', { name: 'Открываем раздел' })).not.toBeInTheDocument();
        expect(screen.getByRole('status', { name: 'Загружаем компонент…' })).toBeInTheDocument();
        expect(document.querySelector('.component-editor-screen .tw-skeleton[data-skeleton="tree"]')).not.toBeNull();
    });
});

it('shows and clears the compatibility rail badge when blocking problems change', () => {
    const view = renderEditor();
    expect(screen.queryByLabelText('Валидация, есть проблемы совместимости')).not.toBeInTheDocument();
    hookState.compatibilityCount = 2;
    view.rerender(editor());
    expect(screen.getByLabelText('Валидация, есть проблемы совместимости')).toBeInTheDocument();
    hookState.compatibilityCount = 0;
    view.rerender(editor());
    expect(screen.queryByLabelText('Валидация, есть проблемы совместимости')).not.toBeInTheDocument();
});

it('loads the theme switcher only after the root resolves its publication boundary', async () => {
    resetQueryCache();
    const list = vi.spyOn(themesApi, 'list').mockResolvedValue([]);
    hookState.loading = true;
    hookState.readOnly = true;
    const view = renderEditor();
    await act(async () => {
        await Promise.resolve();
    });
    expect(list).not.toHaveBeenCalled();
    rememberDsReadBoundary('/api/projects/project-1/design-systems/ds-1', {
        designSystemId: 'ds-1',
        accessMode: 'public',
        versionId: 'publication-from-root',
        version: '0.1.0',
    });
    hookState.loading = false;
    view.rerender(editor());
    await waitFor(() =>
        expect(list).toHaveBeenCalledWith('project-1', 'ds-1', expect.anything(), 'publication-from-root'),
    );
});
