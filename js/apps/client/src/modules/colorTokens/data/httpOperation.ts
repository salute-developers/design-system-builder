import { httpFailure } from '../../../api/editorHttp';

import { ColorTokenOperationError } from '../application/colorTokenRepository';

const toError = (error: unknown) => {
    const failure = httpFailure(error);
    if (!failure) return new ColorTokenOperationError('network', 'Сервис недоступен, изменения не сохранены');
    const { status, code, message, address, editRevision } = failure;
    const kind = status === 409 && code === 'TENANT_EDIT_CONFLICT' ? 'conflict' : failure.kind;
    return new ColorTokenOperationError(kind, message, code, address, editRevision);
};

/** Запрос операции `ds-service`: отказ переводится в `ColorTokenOperationError`. */
export const callOperation = async <T>(operation: () => Promise<{ data: T }>): Promise<T> => {
    try {
        return (await operation()).data;
    } catch (error) {
        throw toError(error);
    }
};
