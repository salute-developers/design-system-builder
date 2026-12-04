import { designSystemsApi } from '../data/designSystemsApi';

/** Отправляет исходный ZIP; проверкой и всеми записями импорта управляет backend. */
export const importThemeFile = (
    projectId: string,
    projectName: string,
    name: string,
    archive: File,
    idempotencyKey: string,
) => designSystemsApi.importArchive(projectId, archive, name, projectName, idempotencyKey);
