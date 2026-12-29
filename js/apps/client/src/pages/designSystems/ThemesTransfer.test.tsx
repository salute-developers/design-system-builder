import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import JSZip from 'jszip';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter } from 'react-router-dom';
import { ApiError } from '../../api';
import { designSystemsApi } from '../../modules/designSystems/data/designSystemsApi';
import type { ThemeTenant } from '../../modules/themes/domain/theme';
import { ThemesSettingsSection } from './ThemesSettingsSection';

const theme = (id: string, name: string) =>
    ({
        id,
        name,
        designSystemId: 'ds-1',
        editRevision: 0,
        colorConfig: {},
        preview: { surfaceLight: '#fff', accentLight: '#00f', surfaceDark: '#000', accentDark: '#0ff' },
    }) as unknown as ThemeTenant;

const renderSection = (allowed: boolean) =>
    render(
        <MemoryRouter>
            <ThemesSettingsSection
                projectId="project-1"
                designSystemId="ds-1"
                themes={[theme('t-light', 'Light')]}
                canWrite
                canDelete={false}
                canExport={allowed}
                canImport={allowed}
                systemName="brand"
            />
        </MemoryRouter>,
    );

const zipFile = async (files: Record<string, string>, name = 'themes.zip') => {
    const zip = new JSZip();
    Object.entries(files).forEach(([path, content]) => zip.file(path, content));
    return new File([await zip.generateAsync({ type: 'uint8array' })], name, { type: 'application/zip' });
};

const choose = async (file: File) => {
    fireEvent.click(screen.getByRole('button', { name: 'Импортировать темы' }));
    fireEvent.change(await screen.findByLabelText('Архив тем'), { target: { files: [file] } });
};

beforeEach(() => {
    vi.restoreAllMocks();
    Object.assign(URL, { createObjectURL: vi.fn(() => 'blob:x'), revokeObjectURL: vi.fn() });
});

afterEach(cleanup);

describe('theme export and import in design system settings', () => {
    it('hides export and import without the permission', () => {
        renderSection(false);
        expect(screen.queryByRole('button', { name: 'Экспортировать' })).not.toBeInTheDocument();
        expect(screen.queryByRole('button', { name: 'Импортировать темы' })).not.toBeInTheDocument();
    });

    it('exports one theme under the fallback file name', async () => {
        const exported = vi
            .spyOn(designSystemsApi, 'exportArchive')
            .mockResolvedValue({ blob: new Blob(['zip']), fileName: null });
        const names: string[] = [];
        vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
            names.push(this.download);
        });
        renderSection(true);
        fireEvent.click(screen.getByRole('button', { name: 'Экспортировать' }));
        await waitFor(() => expect(names).toEqual(['brand-Light.zip']));
        expect(exported).toHaveBeenCalledWith('project-1', 'ds-1', 't-light');
    });

    it('shows a retry when the export fails and the server reason for 409', async () => {
        const exported = vi.spyOn(designSystemsApi, 'exportArchive').mockRejectedValue(new ApiError(500));
        renderSection(true);
        fireEvent.click(screen.getByRole('button', { name: 'Экспортировать' }));
        const retry = await screen.findByRole('button', { name: 'Ошибка, повторить' });
        expect(retry).toBeEnabled();
        exported.mockRejectedValue(new ApiError(409, 'DESIGN_SYSTEM_NOT_EXPORTABLE', 'Подписи групп палитры совпадают'));
        fireEvent.click(retry);
        expect(await screen.findByRole('button', { name: 'Подписи групп палитры совпадают' })).toBeInTheDocument();
    });

    it('lists archive themes, marks existing ones and sends the checked names', async () => {
        const imported = vi.spyOn(designSystemsApi, 'importTenants').mockResolvedValue({
            designSystemId: 'ds-1',
            tenants: [{ id: 't-dark', name: 'Dark' }],
        });
        renderSection(true);
        await choose(
            await zipFile({
                'light/meta.json': JSON.stringify({ name: 'light', tokens: [] }),
                'dark/meta.json': JSON.stringify({ name: 'Dark', tokens: [] }),
            }),
        );
        const dialog = await screen.findByRole('dialog');
        const light = await within(dialog).findByRole('checkbox', { name: /light/ });
        expect(light).not.toBeChecked();
        expect(within(dialog).getByText('уже есть')).toBeInTheDocument();
        expect(within(dialog).getByRole('checkbox', { name: /Dark/ })).toBeChecked();
        fireEvent.click(within(dialog).getByRole('button', { name: 'Импортировать' }));
        await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
        expect(imported).toHaveBeenCalledExactlyOnceWith('project-1', 'ds-1', expect.any(File), ['Dark'], expect.any(String));
    });

    it('keeps the dialog open with the server conflict and disables import without checked themes', async () => {
        vi.spyOn(designSystemsApi, 'importTenants').mockRejectedValue(
            new ApiError(409, 'TENANT_NAME_CONFLICT', 'В дизайн-системе уже есть темы: Dark'),
        );
        renderSection(true);
        await choose(await zipFile({ 'dark/meta.json': JSON.stringify({ name: 'Dark', tokens: [] }) }));
        const dialog = await screen.findByRole('dialog');
        const dark = await within(dialog).findByRole('checkbox', { name: /Dark/ });
        const submit = within(dialog).getByRole('button', { name: 'Импортировать' });
        fireEvent.click(dark);
        expect(submit).toBeDisabled();
        fireEvent.click(dark);
        fireEvent.click(submit);
        expect(await within(dialog).findByRole('alert')).toHaveTextContent('уже есть темы: Dark');
        expect(screen.getByRole('dialog')).toBeInTheDocument();
    });

    it('reports an archive without themes before any request', async () => {
        const imported = vi.spyOn(designSystemsApi, 'importTenants');
        renderSection(true);
        await choose(await zipFile({ 'meta.json': JSON.stringify({ name: 'old', tokens: [] }) }));
        expect(await screen.findByRole('alert')).toHaveTextContent('Архив не содержит тем');
        expect(imported).not.toHaveBeenCalled();
    });
});
