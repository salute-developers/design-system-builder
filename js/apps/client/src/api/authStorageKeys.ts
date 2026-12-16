// Клиент передаёт базовый путь сборки, а после входа в браузере уже открыт вложенный маршрут.
export function getAuthStorageKeys({ origin, pathname }: Pick<URL, 'origin' | 'pathname'>) {
    const isSddsProd = origin === 'https://sdds.sberdevices.ru' && /^\/design-system-builder(?:\/|$)/.test(pathname);
    const prefix = isSddsProd ? 'auth.dsb.prod.' : 'auth.';

    return {
        accessToken: `${prefix}access_token`,
        refreshToken: `${prefix}refresh_token`,
        expiresAt: `${prefix}expires_at`,
    };
}
