import JSZip from 'jszip';

/** Имя темы так, как его нормализует сервер: обрезка и схлопывание пробелов. */
export const normalizeArchiveTenantName = (name: string) => name.trim().replace(/\s+/g, ' ');

/**
 * Имена тем архива для окна выбора: `name` из `meta.json` каждой папки верхнего уровня, без служебных записей
 * архиваторов. Остальную проверку архива делает сервер. Пустой список — в архиве нет тем.
 */
export const readArchiveTenants = async (file: Blob): Promise<string[]> => {
    const zip = await JSZip.loadAsync(file);
    const metas = Object.values(zip.files).filter((entry) => {
        const parts = entry.name.split('/');
        return !entry.dir && parts.length === 2 && parts[1] === 'meta.json' && parts[0] !== '__MACOSX';
    });
    const names = await Promise.all(
        metas.map(async (entry) => {
            try {
                const meta = JSON.parse(await entry.async('string')) as { name?: unknown };
                return typeof meta.name === 'string' ? normalizeArchiveTenantName(meta.name) : '';
            } catch {
                return '';
            }
        }),
    );
    return names.filter(Boolean).sort((a, b) => a.toLowerCase().localeCompare(b.toLowerCase()));
};
