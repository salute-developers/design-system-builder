import type { EditorContextKey } from './editorContracts';

/** Фактический режим и опубликованная граница адресного просмотра; не является разрешением на сервере. */
export type DsReadBoundary = {
    designSystemId: string;
    version?: string;
    versionId?: string;
    accessMode?: 'project' | 'public';
    /** Граница подтверждена только запросом с явным селектором версии. */
    requiresVersionSelector?: true;
};
const boundaries = new Map<string, DsReadBoundary>();
export const readBoundaryForRoot = (root: string) => boundaries.get(root);
const listeners = new Set<() => void>();
export const subscribeDsReadBoundary = (notify: () => void) => {
    listeners.add(notify);
    return () => {
        listeners.delete(notify);
    };
};
export const rememberDsReadBoundary = (root: string, boundary: DsReadBoundary, explicitVersion = false) => {
    const previous = boundaries.get(root);
    const knownDefault =
        previous &&
        !previous.requiresVersionSelector &&
        previous.accessMode === boundary.accessMode &&
        previous.versionId === boundary.versionId;
    boundaries.set(root, explicitVersion && !knownDefault ? { ...boundary, requiresVersionSelector: true } : boundary);
    listeners.forEach((notify) => notify());
};
export const clearDsReadBoundaries = () => {
    boundaries.clear();
    listeners.forEach((notify) => notify());
};
export const getDsReadBoundary = (projectId: string, designSystemId: string) =>
    readBoundaryForRoot(`/api/projects/${projectId}/design-systems/${designSystemId}`);
export const isPublicDsRead = (context: Pick<EditorContextKey, 'projectId' | 'designSystemId'>) =>
    getDsReadBoundary(context.projectId, context.designSystemId)?.accessMode === 'public';

interface BoundaryResponseRequest {
    root?: string;
    pathname: string;
    params?: Record<string, unknown>;
    consumers: ReadonlySet<{ href: string }>;
    current: boolean;
}

/** Маршруты разделов одной темы используют общее корневое чтение. */
const readLocationKey = (href: string) => {
    const url = new URL(href);
    const editor = url.pathname.match(/^(.*\/projects\/[^/]+\/design-systems\/[^/]+\/themes\/[^/]+)(?:\/|$)/);
    if (!editor) return href;
    return JSON.stringify([
        url.origin,
        editor[1],
        url.searchParams.getAll('version'),
        url.searchParams.getAll('versionId'),
    ]);
};

/** Проверяет ответ до записи границы; старый экран не меняет контекст текущего просмотра. */
export const receiveDsReadBoundary = (request: BoundaryResponseRequest, raw: unknown) => {
    if (!request.root || typeof raw !== 'string') return;
    const actual = JSON.parse(raw) as DsReadBoundary;
    const expectedId = request.root.split('/').slice(-1)[0];
    if (actual?.designSystemId !== expectedId) throw new Error('DS_READ_CONTEXT_MISMATCH');
    const rootRead = request.pathname === request.root;
    const missingPublication = [actual.accessMode === 'public', rootRead, !actual.versionId].every(Boolean);
    if (missingPublication) {
        throw new Error('DS_READ_CONTEXT_MISSING_PUBLICATION');
    }
    const selected = request.params ?? {};
    const selectors: Array<'versionId' | 'version'> = ['versionId', 'version'];
    const matches = selectors.every((name) => selected[name] === undefined || actual[name] === selected[name]);
    if (!matches) throw new Error('DS_READ_CONTEXT_MISMATCH');
    if (
        rootRead &&
        request.current &&
        Array.from(request.consumers).some(({ href }) => readLocationKey(href) === readLocationKey(window.location.href))
    ) {
        rememberDsReadBoundary(
            request.root,
            actual,
            selectors.some((name) => selected[name] !== undefined),
        );
    }
};
