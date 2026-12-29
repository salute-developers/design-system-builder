import JSZip from 'jszip';
import { describe, expect, it } from 'vitest';
import { fileNameFromDisposition } from '../data/designSystemsApi';
import { readArchiveTenants } from './readArchiveTenants';

const archive = async (files: Record<string, string>) => {
    const zip = new JSZip();
    Object.entries(files).forEach(([path, content]) => zip.file(path, content));
    return new Blob([await zip.generateAsync({ type: 'uint8array' })]);
};

describe('design system archive transfer', () => {
    it('prefers the extended file name and falls back to the plain one', () => {
        expect(
            fileNameFromDisposition(
                "attachment; filename=\"____-Light.zip\"; filename*=UTF-8''%D0%A1%D0%B1%D0%B5%D1%80-Light.zip",
            ),
        ).toBe('Сбер-Light.zip');
        expect(fileNameFromDisposition('attachment; filename="brand.zip"')).toBe('brand.zip');
        expect(fileNameFromDisposition('attachment')).toBeNull();
        expect(fileNameFromDisposition(undefined)).toBeNull();
    });

    it('reads tenant names only from meta.json of top-level folders', async () => {
        const names = await readArchiveTenants(
            await archive({
                'palette.json': '{}',
                'light/meta.json': JSON.stringify({ name: '  Light  theme ', tokens: [] }),
                'dark/meta.json': JSON.stringify({ name: 'Dark', tokens: [] }),
                'dark/web/web_color.json': '{}',
                '__MACOSX/dark/meta.json': JSON.stringify({ name: 'junk' }),
                'broken/meta.json': '{',
                'nested/inner/meta.json': JSON.stringify({ name: 'nested' }),
            }),
        );
        expect(names).toEqual(['Dark', 'Light theme']);
        expect(await readArchiveTenants(await archive({ 'meta.json': JSON.stringify({ name: 'root' }) }))).toEqual([]);
    });
});
