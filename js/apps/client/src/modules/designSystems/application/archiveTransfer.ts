import { useState } from 'react';
import { ApiError } from '../../../shared/data/apiRequest';

/**
 * Текст отказа импорта архива: для статусов [withMessage] — диагностика сервера, для остальных — [texts] по статусу,
 * иначе [fallback].
 */
export const archiveErrorText = (
    error: unknown,
    fallback: string,
    texts: Record<number, string>,
    withMessage: number[] = [400],
) => {
    const status = error instanceof ApiError ? error.status : null;
    if (status === null) return fallback;
    return withMessage.includes(status) ? (error as ApiError).message : (texts[status] ?? fallback);
};

/**
 * Состояние кнопки экспорта архива. При `409` подпись показывает причину сервера: данные не помещаются в архив,
 * и повтор её не исправит.
 */
export const useArchiveExport = (download: () => Promise<void>) => {
    const [busy, setBusy] = useState(false);
    const [failure, setFailure] = useState('');
    const run = async () => {
        setBusy(true);
        try {
            await download();
            setFailure('');
            return true;
        } catch (error) {
            const reason = error instanceof ApiError && error.status === 409 ? error.publicMessage : undefined;
            setFailure(reason ?? 'Ошибка, повторить');
            return false;
        } finally {
            setBusy(false);
        }
    };
    return { run, busy, label: busy ? 'Экспортируем…' : failure || 'Экспортировать' };
};
