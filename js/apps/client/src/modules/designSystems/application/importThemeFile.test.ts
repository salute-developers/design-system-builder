import { expect, it, vi } from 'vitest';
const { upload } = vi.hoisted(() => ({ upload: vi.fn() }));
vi.mock('../data/designSystemsApi', () => ({ designSystemsApi: { importArchive: upload } }));
import { importThemeFile } from './importThemeFile';

it('passes the original ZIP and retry key without parsing the archive', async () => {
    const file = new File(['not parsed by the client'], 'theme.zip');
    const result = { designSystemId: 'system', tenantId: 'theme', name: 'brand' };
    upload.mockResolvedValueOnce(result);
    expect(await importThemeFile('p', 'Project', '', file, 'retry-key')).toBe(result);
    expect(upload).toHaveBeenCalledExactlyOnceWith('p', file, '', 'Project', 'retry-key');
});
