import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';

const chunk = vi.hoisted(() => {
    let resolve!: () => void;
    const ready = new Promise<void>((complete) => { resolve = complete; });
    return { ready, resolve };
});

vi.mock('./modules/documentation/DocumentationPage', async () => {
    await chunk.ready;
    return { default: () => <div>Документ загружен</div> };
});

import App from './App';
import { authService } from './api';

afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    window.history.pushState({}, '', '/');
});

it('показывает оболочку до загрузки модуля и не переводит к удалённой теме из URL', async () => {
    vi.spyOn(authService, 'isAuthenticated').mockReturnValue(true);
    const url = '/projects/p/design-systems/d/documentation/design.md?themeId=deleted-theme&version=1.0.0';
    window.history.pushState({}, '', url);

    const { container } = render(<App />);

    expect(container.querySelector('.builder-shell.document-shell')).toBeInTheDocument();
    expect(screen.getByRole('main')).toBeVisible();
    expect(screen.getByRole('complementary', { name: 'Файлы документации' })).toHaveTextContent('DESIGN.md');
    expect(screen.getByTestId('editor-nav-documentation')).toHaveAttribute('aria-current', 'page');
    expect(screen.getByRole('status', { name: 'Загрузка документации' })).toHaveAttribute('aria-busy', 'true');
    expect(container.querySelector('[data-skeleton]')).toBeInTheDocument();
    const colors = screen.getByTestId('editor-nav-colors');
    expect(colors).toBeDisabled();
    fireEvent.click(colors);
    expect(window.location.pathname + window.location.search).toBe(url);

    await act(async () => { chunk.resolve(); });

    expect(await screen.findByText('Документ загружен')).toBeVisible();
    expect(screen.queryByRole('status', { name: 'Загрузка документации' })).not.toBeInTheDocument();
});
