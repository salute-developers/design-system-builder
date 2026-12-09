import { readBoundaryForRoot, receiveDsReadBoundary, clearDsReadBoundaries } from './dsReadBoundary';
import { abortableDelay as delay } from './abortableDelay';
import { CanceledError, isAxiosError, type AxiosRequestConfig, type AxiosResponse } from 'axios';
import { authService } from './authService';
import { http } from './http';
import type { EditorContextKey } from './editorContracts';
import { API_GATEWAY_URL } from './constants';
import { EditorReadQueue } from './editorReadQueue';

type Entry = { controller: AbortController; users: Set<{ href: string }>; promise: Promise<AxiosResponse> };
const pending = new Map<string, Entry>();
const confirmed = new Map<string, { response: AxiosResponse; expiresAt: number; url: string; mutable: boolean }>();
const metadataRevisions = new Map<string, number>();
const metadataSeenAt = new Map<string, number>();
export const getEditorMetadataRevision = (context: EditorContextKey) =>
    metadataRevisions.get(`${context.projectId}:${context.designSystemId}:${context.versionId ?? 'draft'}`) ?? 0;

const dsRoot = (url: string) =>
    new URL(url, API_GATEWAY_URL || window.location.origin).pathname.match(
        /^(\/api\/projects\/[^/]+\/design-systems\/[^/]+)(?:\/|$)/,
    )?.[1];

const normalizedUrl = (url: string) => new URL(url, API_GATEWAY_URL || window.location.origin).href;

/** Инвалидирует только перечисленные ресурсы; скрытые потребители не запускаются. */
export const invalidateEditorResources = (urls: string[]) => {
    epoch++;
    const selected = new Set(urls.map(normalizedUrl));
    for (const [key, value] of confirmed) if (selected.has(value.url)) confirmed.delete(key);
};

const normalize = (value: unknown): unknown => {
    if (Array.isArray(value)) return value.map(normalize);
    if (value && typeof value === 'object')
        return Object.fromEntries(
            Object.entries(value as Record<string, unknown>)
                .sort(([left], [right]) => left.localeCompare(right))
                .map(([key, item]) => [key, normalize(item)]),
        );
    return value;
};
const readQueue = new EditorReadQueue();
let epoch = 0;

/** Новое чтение после подтверждённой записи не присоединяется к запросу старого состояния. */
export const invalidateEditorReads = (
    context?: Pick<EditorContextKey, 'projectId'>,
    options: { includeMetadata?: boolean } = {},
) => {
    epoch++;
    for (const [key, value] of confirmed) {
        const path = new URL(value.url).pathname;
        const root = `/api/projects/${context?.projectId}/design-systems`;
        const scope = {
            mutable: value.mutable || options.includeMetadata === true,
            designSystems: /\/design-systems(?:\/|$)/.test(path),
            project: !context || path === root || path.startsWith(`${root}/`),
        };
        if (Object.values(scope).every(Boolean)) confirmed.delete(key);
    }
};

authService.onSessionReset(() => {
    for (const entry of pending.values()) entry.controller.abort();
    pending.clear();
    clearDsReadBoundaries();
    confirmed.clear();
    metadataRevisions.clear();
    metadataSeenAt.clear();
    epoch++;
    readQueue.reset();
});

/** Объединяет чтения; явно выбранные справочники допускают ограниченное переиспользование результата. */
export function readEditor<T>(
    url: string,
    config: Pick<AxiosRequestConfig, 'signal' | 'params'> = {},
    exportBody?: unknown,
    freshFor = 0,
): Promise<AxiosResponse<T>> {
    const { signal, ...request } = config;
    const consumer = { href: window.location.href };
    const root = dsRoot(url);
    const pathname = new URL(url, API_GATEWAY_URL || window.location.origin).pathname;
    const params = { ...request.params };
    const rootRead = pathname === root;
    const selectorNames = ['versionId', 'version'];
    const implicitSelection = params.versionId === undefined && params.version === undefined;
    if (rootRead && implicitSelection) {
        const selected = new URLSearchParams(window.location.search);
        for (const name of selectorNames) {
            const value = selected.get(name);
            if (value !== null) params[name] = value;
        }
    }
    const boundary = root ? readBoundaryForRoot(root) : undefined;
    const dependentPublication = {
        resource: !rootRead,
        history: !pathname.includes('/versions'),
        implicit: implicitSelection,
        publication: boundary?.versionId,
    };
    if (Object.values(dependentPublication).every(Boolean)) params.versionId = boundary?.versionId;
    request.params = Object.keys(params).length ? params : undefined;
    const resourceUrl = normalizedUrl(url);
    const path = new URL(resourceUrl).pathname;
    const catalogRead =
        /^\/api\/projects(?:\/[^/]+(?:\/members)?)?$/.test(path) && !path.endsWith('/member-candidates');
    const ttl = freshFor || (catalogRead && exportBody === undefined ? 30_000 : 0);
    if (signal?.aborted) return Promise.reject(new CanceledError());
    const resourceKey = JSON.stringify([
        authService.getCurrentUser()?.id,
        resourceUrl,
        normalize(request.params ?? null),
        exportBody === undefined ? 'GET' : 'POST',
        normalize(exportBody),
    ]);
    for (const [key, value] of confirmed) {
        if (value.expiresAt <= Date.now()) confirmed.delete(key);
    }
    for (const [key, time] of metadataSeenAt) if (Date.now() - time > 600_000) metadataSeenAt.delete(key);
    const cached = ttl > 0 ? confirmed.get(resourceKey) : undefined;
    if (cached) return Promise.resolve(cached.response as AxiosResponse<T>);
    const key = JSON.stringify([epoch, resourceKey]);
    const requestEpoch = epoch;
    let entry = pending.get(key);
    if (!entry) {
        const controller = new AbortController();
        const users: Entry['users'] = new Set();
        const run = async () => {
            for (let attempt = 0; ; attempt++) {
                const background = /\/changes(?:\/|$)|\/component-templates$/.test(path);
                const release = await readQueue.acquire(controller.signal, background);
                let failure: unknown;
                try {
                    // Даёт StrictMode возможность присоединить владельца до отправки.
                    await delay(0, controller.signal);
                    if (controller.signal.aborted) throw new CanceledError();
                    const response =
                        exportBody === undefined
                            ? await http.get<T>(url, { ...request, signal: controller.signal })
                            : await http.post<T>(url, exportBody, { ...request, signal: controller.signal });
                    if (controller.signal.aborted) throw new CanceledError();
                    receiveDsReadBoundary(
                        {
                            root,
                            pathname,
                            params: request.params,
                            consumers: users,
                            current: epoch === requestEpoch,
                        },
                        response.headers?.['x-ds-read-context'],
                    );
                    if (ttl > 0 && response.headers?.['cache-control'] !== 'no-store' && epoch === requestEpoch) {
                        confirmed.set(resourceKey, {
                            response,
                            expiresAt: Date.now() + ttl,
                            url: resourceUrl,
                            mutable: ttl === 30_000,
                        });
                        if (ttl >= 300_000) {
                            const projectId = path.match(/^\/api\/projects\/([^/]+)\/design-systems\//)?.[1];
                            if (projectId && metadataSeenAt.has(resourceKey)) {
                                const designSystemId = path.match(/\/design-systems\/([^/]+)/)?.[1];
                                const group = `${projectId}:${designSystemId}:${request.params?.versionId ?? 'draft'}`;
                                metadataRevisions.set(group, (metadataRevisions.get(group) ?? 0) + 1);
                            }
                            metadataSeenAt.set(resourceKey, Date.now());
                        }
                    }
                    return response;
                } catch (error) {
                    failure = error;
                } finally {
                    release();
                }
                const error = failure;
                const status = isAxiosError(error) ? error.response?.status : undefined;
                if ([401, 403].includes(status ?? 0)) confirmed.clear();
                const retry = {
                    active: !controller.signal.aborted,
                    attempts: attempt < 2,
                    temporary: [429, 503].includes(status ?? 0),
                };
                if (!Object.values(retry).every(Boolean)) throw error;
                await delay(500 * (attempt + 1), controller.signal);
            }
        };
        entry = { controller, users, promise: run() };
        const created = entry;
        pending.set(key, created);
        void created.promise
            .finally(() => {
                if (pending.get(key) === created) pending.delete(key);
            })
            .catch(() => undefined);
    }
    const shared = entry;
    shared.users.add(consumer);
    return new Promise((resolve, reject) => {
        let settled = false;
        const finish = (failure?: unknown, value?: AxiosResponse) => {
            if (settled) return;
            settled = true;
            signal?.removeEventListener?.('abort', cancel);
            shared.users.delete(consumer);
            if (failure) reject(failure);
            else resolve(value as AxiosResponse<T>);
            // StrictMode может тут же присоединить нового владельца этого же чтения.
            queueMicrotask(() => {
                if (shared.users.size === 0 && pending.get(key) === shared) {
                    pending.delete(key);
                    shared.controller.abort();
                }
            });
        };
        const cancel = () => finish(new CanceledError());
        signal?.addEventListener?.('abort', cancel, { once: true });
        if (signal?.aborted) cancel();
        shared.promise.then(
            (value) => finish(undefined, value),
            (error) => finish(error),
        );
    });
}
