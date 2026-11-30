import { useEffect, useState } from 'react';

import type { EditorContextKey } from '../../api/editorContracts';
import { apiRoot, readRequest } from '../../api/editorHttp';
import { readEditor } from '../../api/editorReads';
import type { ColorState } from '../../modules/colorTokens';

export type DeletionTarget = { tokenId: string; state?: ColorState } | { groupId: string };

export const deletionReads = {
    async load(context: EditorContextKey, signal: AbortSignal, target: DeletionTarget): Promise<string[]> {
        const request = readRequest(context, signal);
        const response = await readEditor<{ components: string[] }>(
            `${apiRoot(context.projectId, context.designSystemId)}/color-token-usages`,
            { ...request, params: { ...request.params, ...target } },
        );
        return response.data.components;
    },
};

/** Результат относится только к открытому окну и контексту. При ошибке экран предупреждает о неполном списке. */
export const useDeletionComponents = (context: EditorContextKey, target: DeletionTarget | null) => {
    const [state, setState] = useState<{
        context: EditorContextKey;
        target: DeletionTarget;
        names: string[] | null;
    } | null>(null);
    useEffect(() => {
        if (!target) return;
        const controller = new AbortController();
        deletionReads.load(context, controller.signal, target).then(
            (names) => controller.signal.aborted || setState({ context, target, names }),
            () => controller.signal.aborted || setState({ context, target, names: null }),
        );
        return () => controller.abort();
    }, [context, target]);
    const current = state?.context === context && state.target === target ? state : null;
    return { names: current && (current.names ?? []), failed: current?.names === null };
};
