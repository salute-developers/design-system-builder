// На SDDS старые ключи уже заняты dev-клиентом. Прод начинает с отдельной сессии.
const isSddsProd =
    import.meta.env.BASE_URL === '/design-system-builder/' &&
    globalThis.location?.origin === 'https://sdds.sberdevices.ru';
const authPrefix = isSddsProd ? 'auth.dsb.prod.' : 'auth.';

export const ACCESS_KEY = `${authPrefix}access_token`;
export const REFRESH_KEY = `${authPrefix}refresh_token`;
export const EXPIRES_AT_KEY = `${authPrefix}expires_at`;

export const API_GATEWAY_URL = import.meta.env.VITE_API_GATEWAY_URL || '';
export const AUTH_URL = `${API_GATEWAY_URL}/auth/token`;
export const LOGOUT_URL = `${API_GATEWAY_URL}/auth/logout`;
export const PROJECTS_URL = `${API_GATEWAY_URL}/api/projects`;
export const CLIENT_ID = `${import.meta.env.VITE_CLIENT_ID}`;

export const REQUEST_ACCESS_URL = import.meta.env.VITE_REQUEST_ACCESS_URL || 'mailto:sdds@sberdevices.ru';
