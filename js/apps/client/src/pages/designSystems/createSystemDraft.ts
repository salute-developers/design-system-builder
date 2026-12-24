import type { CreateDesignSystemInput } from '../../modules/designSystems/domain/designSystem';

export interface CreateAttempt extends CreateDesignSystemInput {
    key: string;
}

export interface CreateDraft {
    seedPlatforms?: CreateDesignSystemInput['seedPlatforms'];
    name: string;
    attempt?: CreateAttempt;
    coreLabel?: string;
    asynchronous?: boolean;
    operationId?: string;
}

/** Черновик ограничен вкладкой, пользователем и проектом. Токены входа здесь не хранятся. */
export function createDraftStorage(projectId: string, user: string | null) {
    const key = JSON.stringify(['create-design-system', projectId, user]);
    function withStorage<T>(fallback: T, operation: (storage: Storage) => T): T {
        try {
            return user ? operation(window.sessionStorage) : fallback;
        } catch {
            // Браузер может запретить доступ к хранилищу или исчерпать квоту.
            return fallback;
        }
    }

    function read(): CreateDraft {
        const empty = { name: '' };
        return withStorage(empty, (storage) => {
            const saved = JSON.parse(storage.getItem(key) ?? 'null');
            return typeof saved?.name === 'string' ? saved : empty;
        });
    }

    function write(value: CreateDraft) {
        return withStorage(false, (storage) => {
            storage.setItem(key, JSON.stringify(value));
            return true;
        });
    }

    function clear() {
        withStorage(undefined, (storage) => storage.removeItem(key));
    }

    return { read, write, clear };
}
