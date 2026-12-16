import { ACCESS_KEY, EXPIRES_AT_KEY, REFRESH_KEY } from './constants';

const sessionKeys = new Set([ACCESS_KEY, REFRESH_KEY, EXPIRES_AT_KEY]);

export const listenAuthChanges = (onChange: () => void) => {
    const handler = (event: StorageEvent) => {
        if (event.key === null || sessionKeys.has(event.key)) {
            onChange();
        }
    };

    window.addEventListener('storage', handler);

    return () => window.removeEventListener('storage', handler);
};
