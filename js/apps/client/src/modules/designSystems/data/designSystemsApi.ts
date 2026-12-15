import { readEditor } from '../../../api/editorReads';
import { invalidateQueryCache } from '../../../shared/data/useLoad';
import { http } from '../../../api/http';
import { apiRequest } from '../../../shared/data/apiRequest';
import type {
    ComposeCoreOptionsPage,
    CreateDesignSystemInput,
    DesignSystem,
    DesignSystemTokenDefinition,
    ImportedDesignSystem,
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
    tokens: (projectId: string, id: string) =>
        apiRequest<DesignSystemTokenDefinition[]>(() => http.get(dsPath(projectId, `/design-systems/${id}/tokens`))),
};
