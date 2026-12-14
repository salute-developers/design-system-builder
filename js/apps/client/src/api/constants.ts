import { getAuthStorageKeys } from './authStorageKeys';

const keys = getAuthStorageKeys({ origin: globalThis.location?.origin, pathname: import.meta.env.BASE_URL });

export const ACCESS_KEY = keys.accessToken;
export const REFRESH_KEY = keys.refreshToken;
export const EXPIRES_AT_KEY = keys.expiresAt;

export const API_GATEWAY_URL = import.meta.env.VITE_API_GATEWAY_URL || '';
export const AUTH_URL = `${API_GATEWAY_URL}/auth/token`;
export const LOGOUT_URL = `${API_GATEWAY_URL}/auth/logout`;
export const PROJECTS_URL = `${API_GATEWAY_URL}/api/projects`;
export const CLIENT_ID = `${import.meta.env.VITE_CLIENT_ID}`;

export const REQUEST_ACCESS_URL = import.meta.env.VITE_REQUEST_ACCESS_URL || 'mailto:sdds@sberdevices.ru';
