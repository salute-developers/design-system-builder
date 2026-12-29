import { readEditor } from '../../../api/editorReads';
import { invalidateQueryCache } from '../../../shared/data/useLoad';
import { http } from '../../../api/http';
import axios from 'axios';
import { ApiError, apiRequest } from '../../../shared/data/apiRequest';
import type {
    ComposeCoreOptionsPage,
    CreateDesignSystemInput,
    DesignSystem,
    DesignSystemTokenDefinition,
    ImportedDesignSystem,
    ImportedTenants,
} from '../domain/designSystem';

const projectPath = (suffix = '') => `/api/projects${suffix}`;
const dsPath = (projectId: string, suffix: string) => projectPath(`/${projectId}${suffix}`);

const changed = async <T>(projectId: string, operation: () => Promise<{ data: T }>, id?: string) => {
    const value = await apiRequest<T>(operation);
    invalidateQueryCache(
        'projects',
        `project:${projectId}`,
        `systems:${projectId}`,
        ...(id ? [`system:${projectId}:${id}`] : []),
    );
    return value;
};

export type CreationStatus =
    | { id: string; state: 'pending' | 'running' }
    | { id: string; state: 'succeeded'; system: DesignSystem }
    | { id: string; state: 'failed'; status: number; error: { code?: string; message?: string } };

export const designSystemsApi = {
    list: (projectId: string, signal?: AbortSignal) =>
        apiRequest<DesignSystem[]>(() =>
            readEditor<DesignSystem[]>(dsPath(projectId, '/design-systems'), { signal }, undefined, 30_000),
        ),
    get: (projectId: string, id: string, signal?: AbortSignal, freshFor = 30_000) =>
        apiRequest<DesignSystem>(() =>
            readEditor<DesignSystem>(dsPath(projectId, `/design-systems/${id}`), { signal }, undefined, freshFor),
        ),
    composeCoreOptions: (projectId: string, cursor?: string | null, signal?: AbortSignal) =>
        apiRequest<ComposeCoreOptionsPage>(() =>
            http.get(dsPath(projectId, '/design-systems/compose-core-options'), { params: { cursor }, signal }),
        ),
    create: (projectId: string, body: CreateDesignSystemInput, key?: string) =>
        changed<DesignSystem>(projectId, () =>
            http.post(
                dsPath(projectId, '/design-systems'),
                { ...body, projectId },
                { headers: { 'Idempotency-Key': key } },
            ),
        ),
    startCreation: (projectId: string, body: CreateDesignSystemInput, key: string, signal: AbortSignal) =>
        apiRequest<CreationStatus>(async () => {
            const response = await http.post(dsPath(projectId, '/design-systems'), { ...body, projectId }, {
                headers: { 'Idempotency-Key': key, Prefer: 'respond-async' }, signal,
            });
            return response.status === 201
                ? { data: { id: response.data.id, state: 'succeeded', system: response.data } }
                : response;
        }),
    creationStatus: (projectId: string, id: string, signal: AbortSignal) =>
        apiRequest<CreationStatus>(() =>
            http.get(dsPath(projectId, `/design-systems/creation-operations/${encodeURIComponent(id)}`), { signal }),
        ),
    importArchive: (projectId: string, archive: File, name: string, projectName: string, key: string) => {
        const body = new FormData();
        body.append('archive', archive);
        if (name.trim()) body.append('name', name.trim());
        if (projectName) body.append('projectName', projectName);
        return changed<ImportedDesignSystem>(projectId, () =>
            http.post(dsPath(projectId, '/design-systems/import'), body, { headers: { 'Idempotency-Key': key } }),
        );
    },
    update: (
        projectId: string,
        id: string,
        body: { name?: string; projectId?: string; visibility?: 'private' | 'public' },
    ) => changed<DesignSystem>(projectId, () => http.patch(dsPath(projectId, `/design-systems/${id}`), body), id),
    remove: (projectId: string, id: string) =>
        changed<void>(projectId, () => http.delete(dsPath(projectId, `/design-systems/${id}`)), id),
    /** Импорт тем архива в существующую систему; [tenants] — имена отмеченных тем. */
    importTenants: (projectId: string, id: string, archive: File, tenants: string[], key: string) => {
        const body = new FormData();
        body.append('archive', archive, archive.name);
        body.append('tenants', JSON.stringify(tenants));
        return apiRequest<ImportedTenants>(() =>
            http.post(dsPath(projectId, `/design-systems/${id}/tenants/import`), body, {
                headers: { 'Idempotency-Key': key },
            }),
        ).then((value) => {
            invalidateQueryCache(`themes:${projectId}:${id}`, `system:${projectId}:${id}`, `systems:${projectId}`);
            return value;
        });
    },
    /** ZIP всей системы или темы [tenantId] и имя файла из `Content-Disposition`. */
    exportArchive: async (projectId: string, id: string, tenantId?: string) => {
        try {
            const response = await http.get<Blob>(dsPath(projectId, `/design-systems/${id}/export`), {
                params: tenantId ? { tenantId } : undefined,
                responseType: 'blob',
            });
            const disposition = response.headers['content-disposition'];
            return {
                blob: response.data,
                fileName: fileNameFromDisposition(typeof disposition === 'string' ? disposition : undefined),
            };
        } catch (error) {
            throw await blobFailure(error);
        }
    },
    tokens: (projectId: string, id: string) =>
        apiRequest<DesignSystemTokenDefinition[]>(() => http.get(dsPath(projectId, `/design-systems/${id}/tokens`))),
};

/** Имя файла из `Content-Disposition`: `filename*` (RFC 5987) важнее ASCII-запасного `filename`. */
export const fileNameFromDisposition = (header = ''): string | null =>
    decoded(/filename\*\s*=\s*[^']*'[^']*'([^;\s]+)/i.exec(header)?.[1]) ??
    /filename\s*=\s*"?([^";]+)/i.exec(header)?.[1]?.trim() ??
    null;

/** Значение `filename*`; некорректная последовательность оставляет запасное имя. */
const decoded = (value: string | undefined) => {
    try {
        return value && decodeURIComponent(value);
    } catch {
        return undefined;
    }
};

/** Ошибка ответа с `responseType: 'blob'`: тело JSON приходит как `Blob`, его разбор — как у [apiRequest]. */
const blobFailure = async (error: unknown) => {
    const response = axios.isAxiosError(error) ? error.response : undefined;
    if (!response) return new ApiError(null);
    const body: { code?: string; message?: string } = await new Response(response.data)
        .json()
        .catch(() => ({}));
    return new ApiError(response.status, body.code, body.message);
};
