import { Link } from 'react-router-dom';
import type { EditorContextKey } from '../../api/editorContracts';

/** Переход к общей отмене пакета из инспектора токена. */
export function TokenResetJournalLink({ context }: { context?: EditorContextKey }) {
    if (!context) return null;
    return (
        <Link to={`/projects/${encodeURIComponent(context.projectId)}/design-systems/${encodeURIComponent(context.designSystemId)}/themes/${encodeURIComponent(context.tenantId)}/changes`}>
            Открыть журнал для отмены группы
        </Link>
    );
}
