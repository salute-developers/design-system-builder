import { designSystemsApi } from '../data/designSystemsApi';

/**
 * Скачивает ZIP, собранный сервером: всю систему или тему [tenant]. Имя файла берётся из `Content-Disposition`, без
 * него — `<система>.zip` или `<система>-<тема>.zip`.
 */
export const downloadDesignSystemArchive = async (
    projectId: string,
    system: { id: string; name: string },
    tenant?: { id: string; name: string },
) => {
    const { blob, fileName } = await designSystemsApi.exportArchive(projectId, system.id, tenant?.id);
    const fallback = tenant ? `${system.name}-${tenant.name}.zip` : `${system.name}.zip`;
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = fileName ?? fallback;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    // Отзыв сразу после click() в части браузеров отменяет начавшееся скачивание.
    setTimeout(() => URL.revokeObjectURL(url), 0);
};
