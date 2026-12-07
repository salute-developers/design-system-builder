import axios from 'axios';

export class ApiError extends Error {
    readonly status: number | null;
    readonly code?: string;

    readonly publicMessage?: string;
    readonly correlationId?: string;

    readonly nextCursor?: string;

    constructor(status: number | null, code?: string, publicMessage?: string, correlationId?: string, nextCursor?: string) {
        super(publicMessage ?? (status === null ? 'Сервис недоступен' : `Ошибка API (${status})`));
        this.status = status;
        this.code = code;
        this.publicMessage = publicMessage;
        this.correlationId = correlationId;
        this.nextCursor = nextCursor;
    }
}

const responseText = (value: unknown) => (typeof value === 'string' ? value.trim() || undefined : undefined);

export const apiRequest = async <T>(operation: () => Promise<{ data: T }>): Promise<T> => {
    try {
        return (await operation()).data;
    } catch (error) {
        if (!axios.isAxiosError(error) || !error.response) throw new ApiError(null);
        const { status, data, headers = {} } = error.response;
        const { code, message, details } = data ?? {};
        throw new ApiError(
            status,
            responseText(code),
            responseText(message),
            responseText(headers['x-correlation-id']),
            responseText(details?.nextCursor),
        );
    }
};
