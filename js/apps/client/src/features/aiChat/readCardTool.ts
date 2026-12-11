import { PROJECTS_URL } from '../../api/constants';
import { apiRoot } from '../../api/editorHttp';
import { http } from '../../api/http';

interface CardRead {
    projectId: string;
    designSystemId: string;
    name: string;
    args: Record<string, unknown>;
    listFilters: Record<string, unknown>;
    signal: AbortSignal;
}

function pathId(value: unknown): string {
    if (typeof value !== 'string' || !value || value === '.' || value === '..') throw new Error('Invalid identifier');
    return encodeURIComponent(value);
}

export async function readCardTool({ projectId, designSystemId, name, args, listFilters, signal }: CardRead) {
    const root = apiRoot(projectId, designSystemId);
    if (name === 'token_values_get' && typeof args.tokenId === 'string' && args.tokenId.trim()) {
        const response = await http.get(root + '/token-values', {
            params: { tokenIds: args.tokenId, version: 'draft' }, signal,
        });
        return response.data;
    }
    if (name === 'tokens_list' && typeof args.cursor === 'string') {
        const filters = Object.fromEntries(Object.entries(listFilters).filter(([key]) =>
            ['type', 'name', 'query', 'groupId', 'limit'].includes(key)));
        const response = await http.get(root + '/tokens', {
            params: { ...filters, version: 'draft', cursor: args.cursor }, signal,
        });
        return { items: response.data, nextCursor: response.headers['x-ds-next-cursor'] };
    }

    // Only the Android XML token reference view needs publication reads.
    const platform = 'android-view';
    if (args.platform !== platform) throw new Error('Unsupported read');
    const publications = PROJECTS_URL + '/' + encodeURIComponent(projectId) + '/documentation/publications';
    if (name === 'documentation_publications_list') {
        const version = typeof args.version === 'string' ? args.version : undefined;
        const response = await http.get(publications, {
            params: { designSystemId, platform, version, limit: 1 },
            signal,
        });
        const context = JSON.parse(response.headers['x-ds-read-context']);
        if (context.designSystemId !== designSystemId) throw new Error('Publication context mismatch');
        return { data: response.data, context };
    }

    const bindings = publications + '/' + pathId(args.publicationId) + '/bindings';
    let response;
    if (name === 'code_binding_search' && args.kind === 'token' && typeof args.subject === 'string') {
        response = await http.get(bindings, { params: { kind: 'token', subject: args.subject, detail: 'summary', limit: 1 }, signal });
    } else if (name === 'code_binding_get' && args.detail === 'full') {
        response = await http.get(bindings + '/' + pathId(args.bindingId), { params: { detail: 'full' }, signal });
    } else {
        throw new Error('Unsupported read');
    }
    // Binding endpoints are scoped to a project. Check the publication's DS before releasing its data to the frame.
    const context = JSON.parse(response.headers['x-ds-read-context']);
    if (context.designSystemId !== designSystemId || context.publicationId !== args.publicationId || context.platform !== platform) {
        throw new Error('Publication context mismatch');
    }
    return { data: response.data, context };
}
