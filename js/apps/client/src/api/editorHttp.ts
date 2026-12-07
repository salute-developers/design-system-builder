import axios from 'axios';
import { PROJECTS_URL } from './constants';
import type { EditorContextKey } from './editorContracts';

export const apiRoot = (projectId: string, designSystemId?: string) =>
    `${PROJECTS_URL}/${projectId}/design-systems/${designSystemId ?? 'catalog'}`;
/** Справочник определений токенов дизайн-системы. */
export const tokenDefinitionsUrl = (context: Pick<EditorContextKey, 'projectId' | 'designSystemId'>) =>
    `${apiRoot(context.projectId, context.designSystemId)}/tokens`;
export const tokenValueKey = (tokenId: string, platform: string | null, mode: string | null) =>
    `${tokenId}:${platform ?? ''}:${mode ?? ''}`;

export const readRequest = (context: EditorContextKey, signal?: AbortSignal) => ({
    signal,
    params: context.versionId ? { versionId: context.versionId } : undefined,
});

/** Оси вариации принадлежат дизайн-системе: чтение вариаций всегда ограничено системой контекста. */
export const variationReadRequest = (context: EditorContextKey, signal?: AbortSignal) => {
    return readRequest(context, signal);
};

export const keepaliveRequest = (keepalive: boolean) =>
    keepalive ? { adapter: 'fetch' as const, fetchOptions: { keepalive: true } } : {};

export const parseMutationMetadata = (
    raw: unknown,
): Array<{ entityType: string; entityId: string; revision: number }> => {
    if (typeof raw !== 'string') return [];
    try {
        const parsed: unknown = JSON.parse(raw);
        return Array.isArray(parsed)
            ? parsed.filter(
                  (item) =>
                      item &&
                      typeof item.entityType === 'string' &&
                      typeof item.entityId === 'string' &&
                      Number.isSafeInteger(item.revision) &&
                      item.revision >= 0,
              )
            : [];
    } catch {
        return [];
    }
};

/** Конверт отказа записи редактора до проверки типов его полей. */
interface EditorHttpErrorBody {
    code?: unknown;
    error?: unknown;
    message?: unknown;
    details?: { field?: unknown; address?: unknown };
    editRevision?: number;
}

const statusKinds: Partial<Record<number, 'forbidden' | 'not-found'>> = { 403: 'forbidden', 404: 'not-found' };
const httpErrorString = (value: unknown) => (typeof value === 'string' ? value : null);

/** Общие поля отказа HTTP; предметные коды и классы ошибок остаются в репозиториях. */
export const httpFailure = (error: unknown) => {
    if (!axios.isAxiosError<EditorHttpErrorBody>(error)) return undefined;
    const { status, data = {} } = error.response ?? {};
    const body = data ?? {};
    const kind: 'forbidden' | 'not-found' | 'network' | 'invalid' =
        statusKinds[status ?? 0] ?? (status === undefined || status >= 500 ? 'network' : 'invalid');
    const fallback = status === undefined ? 'Сервис недоступен, изменения не сохранены' : `Ошибка API (${status})`;
    return {
        status,
        kind,
        message: httpErrorString(body.message) || httpErrorString(body.error) || fallback,
        code: httpErrorString(body.code),
        legacyCode: httpErrorString(body.error),
        field: httpErrorString(body.details?.field),
        address: httpErrorString(body.details?.address),
        editRevision: body.editRevision ?? null,
    };
};
