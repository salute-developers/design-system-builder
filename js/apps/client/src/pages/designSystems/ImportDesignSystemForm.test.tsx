import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { MemoryRouter } from 'react-router-dom';
import { ApiError } from '../../shared/data/apiRequest';
const { upload } = vi.hoisted(() => ({ upload: vi.fn() }));
vi.mock('../../modules/designSystems/application/importThemeFile', () => ({ importThemeFile: upload }));
import { ImportDesignSystemForm } from './ImportDesignSystemForm';

afterEach(() => {
    cleanup();
    vi.clearAllMocks();
});
const renderForm = (onImported = vi.fn()) => {
    render(
        <MemoryRouter>
            <ImportDesignSystemForm projectId="project" projectName="Project" onImported={onImported} />
        </MemoryRouter>,
    );
    return onImported;
};
const choose = (file: File) => fireEvent.change(screen.getByLabelText('Файл темы'), { target: { files: [file] } });

it('uploads an opaque ZIP with an empty name and opens the returned system', async () => {
    const result = { designSystemId: 'system', tenantId: 'theme', name: 'from-server' };
    upload.mockResolvedValueOnce(result);
    const done = renderForm();
    const file = new File(['opaque archive'], 'theme.zip');
    choose(file);
    expect(screen.getByRole('textbox')).toHaveValue('');
    fireEvent.click(screen.getByRole('button', { name: 'Импортировать' }));
    await waitFor(() => expect(done).toHaveBeenCalledWith(result));
    expect(upload).toHaveBeenCalledExactlyOnceWith('project', 'Project', '', file, expect.any(String));
});

it('preserves the key on a network retry and changes it when the name changes', async () => {
    upload.mockRejectedValue(new ApiError(null));
    renderForm();
    choose(new File(['opaque'], 'theme.zip'));
    const submit = async () => {
        fireEvent.click(screen.getByRole('button', { name: 'Импортировать' }));
        await waitFor(() => expect(screen.getByRole('button', { name: 'Импортировать' })).toBeEnabled());
    };
    await submit();
    await submit();
    expect(upload.mock.calls[0][4]).toEqual(upload.mock.calls[1][4]);
    fireEvent.change(screen.getByRole('textbox'), { target: { value: 'another' } });
    await submit();
    expect(upload.mock.calls[2][4]).not.toEqual(upload.mock.calls[0][4]);
});

it('displays server validation and rejects JSON selection without an upload', async () => {
    renderForm();
    choose(new File(['{}'], 'theme.json'));
    expect(screen.getByRole('alert')).toHaveTextContent('Выберите ZIP');
    expect(upload).not.toHaveBeenCalled();
    upload.mockRejectedValueOnce(new ApiError(400, 'THEME_ARCHIVE_INVALID', 'meta.json: conflicting type token'));
    choose(new File(['opaque'], 'theme.zip'));
    fireEvent.click(screen.getByRole('button', { name: 'Импортировать' }));
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('meta.json: conflicting type token'));
});
