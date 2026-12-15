import { http } from '../../api/http';

export interface DesignDocument {
    documentId: string;
    name: 'design.md';
    content: string;
    versionId: string;
    readOnly: boolean;
    editToken: string | null;
    updatedAt: string;
    updatedBy: string;
}
export interface DocumentCreation {
    document: DesignDocument;
    created: boolean;
}
export interface DocumentRepository {
    read(): Promise<DesignDocument | null>;
    draftId(): Promise<string>;
    create(expectedDraftId: string, key: string): Promise<DocumentCreation>;
    save(content: string, editToken: string, key: string): Promise<DesignDocument>;
}
export class DocumentError extends Error {
    readonly code: string;
    readonly uncertain: boolean;
    readonly draftId?: string;
    constructor(code: string, message: string, uncertain = false, draftId?: string) {
        super(message);
        this.code = code;
        this.uncertain = uncertain;
        this.draftId = draftId;
    }
}
export const documentError = (error: unknown): DocumentError => {
    if (error instanceof DocumentError) return error;
    const response = (
        error as {
            response?: { status: number; data?: { code?: string; error?: string; message?: string; draftId?: string } };
        }
    )?.response;
    if (!response)
        return new DocumentError('OUTCOME_UNKNOWN', 'Исход записи неизвестен. Повторите прежний запрос.', true);
    const { code, error: serverCode, message, draftId } = response.data ?? {};
    return new DocumentError(
        code ?? serverCode ?? `HTTP_${response.status}`,
        message ?? 'Не удалось сохранить документ. Ваш текст сохранён в редакторе.',
        response.status >= 500,
        draftId,
    );
};
const documentFields = {
    content: 'string',
    documentId: 'string',
    versionId: 'string',
    readOnly: 'boolean',
    updatedAt: 'string',
    updatedBy: 'string',
} as const;
const checked = (data: DesignDocument, uncertain = false): DesignDocument => {
    const validFields = Object.entries(documentFields).every(
        ([field, type]) => typeof data?.[field as keyof DesignDocument] === type,
    );
    const validToken = data?.readOnly ? data.editToken === null : typeof data?.editToken === 'string';
    if (!validFields || data.name !== 'design.md' || !validToken) {
        throw new DocumentError('INVALID_RESPONSE', 'Сервер вернул некорректный документ.', uncertain);
    }
    return data;
};

export const documentRepository = (
    projectId: string,
    designSystemId: string,
    versionId?: string,
    version?: string,
): DocumentRepository => {
    const root = `/api/projects/${encodeURIComponent(projectId)}/design-systems/${encodeURIComponent(designSystemId)}`;
    const path = `${root}/documents/design`;
    const options = (key: string) => ({ headers: { 'Idempotency-Key': key }, _skipUnavailableRetry: true });
    return {
        async read() {
            try {
                return checked(
                    (
                        await http.get<DesignDocument>(path, {
                            params: versionId
                                ? { versionId, ...(version ? { version } : {}) }
                                : { version: version ?? 'draft' },
                        })
                    ).data,
                );
            } catch (error) {
                if (documentError(error).code === 'DOCUMENT_NOT_FOUND') return null;
                throw error;
            }
        },
        async draftId() {
            const { data } = await http.get<{ draftId?: string }>(root, { params: { version: 'draft' } });
            if (!data.draftId) throw new DocumentError('DRAFT_STALE', 'Не удалось определить активный черновик.');
            return data.draftId;
        },
        async create(expectedDraftId, key) {
            const response = await http.post<DesignDocument>(path, { expectedDraftId }, options(key));
            if (![200, 201].includes(response.status))
                throw new DocumentError('INVALID_RESPONSE', 'Неизвестный результат создания.', true);
            return { document: checked(response.data, true), created: response.status === 201 };
        },
        async save(content, editToken, key) {
            return checked((await http.put<DesignDocument>(path, { content, editToken }, options(key))).data, true);
        },
    };
};
