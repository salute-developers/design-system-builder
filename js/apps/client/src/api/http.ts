import { abortableDelay as retryDelay } from './abortableDelay';
import axios, { type InternalAxiosRequestConfig } from 'axios';

import { API_GATEWAY_URL } from './constants';
import { authService } from './authService';
import { getBaseName } from '../utils/baseName';
import { getEditorClientId } from './editorClientIdentity';
import { reportIncompleteMutationMetadata } from './incompleteMutationMetadata';

export const http = axios.create({ baseURL: API_GATEWAY_URL });

type RetryConfig = InternalAxiosRequestConfig & {
    _skipUnavailableRetry?: boolean;
    _unavailableRetries?: number;
    _sessionGeneration?: number;
    _retry?: boolean;
};
let sessionGeneration = 0;
authService.onSessionReset(() => {
    sessionGeneration += 1;
});

const requireCurrentSession = (request: RetryConfig) => {
    if (request._sessionGeneration !== sessionGeneration) throw new axios.CanceledError('Сессия завершена');
};

const checkSession = (request: RetryConfig) => {
    if (authService.isAuthenticated()) requireCurrentSession(request);
};

const expireSession = async (request: RetryConfig) => {
    checkSession(request);
    const base = getBaseName().replace(/\/$/, '');
    const path = window.location.pathname.slice(base.length);
    const query = new URLSearchParams({ reason: 'expired' });
    if (/^\/projects\/[^/]+\/design-systems\/new$/.test(path)) {
        const importing = new URLSearchParams(window.location.search).get('mode') === 'import';
        query.set('returnTo', importing ? path + '?mode=import' : path);
    }
    try {
        await authService.logout();
    } finally {
        window.location.href = `${base}/login?${query}`;
    }
};

http.interceptors.request.use(async (config) => {
    authService.getSessionSignal();
    if (config.signal?.aborted) throw new axios.CanceledError('Сессия завершена');
    const request = config as RetryConfig;
    request._sessionGeneration ??= sessionGeneration;
    requireCurrentSession(request);
    config.headers['X-DS-Client-Id'] = getEditorClientId();
    try {
        const token = await authService.getValidAccessToken();
        authService.getSessionSignal();
        requireCurrentSession(request);

        if (token) {
            config.headers.Authorization = `Bearer ${token}`;
        }
    } catch (error) {
        if (axios.isCancel(error)) throw error;
        await expireSession(request);

        throw new axios.Cancel('auth refresh failed');
    }

    return config;
});

http.interceptors.response.use(
    (response) => {
        reportIncompleteMutationMetadata(response);
        return response;
    },
    async (error) => {
        authService.getSessionSignal();
        const original = error.config as RetryConfig | undefined;
        if (!original) return Promise.reject(error);
        checkSession(original);
        const { method = '', _unavailableRetries: retries = 0 } = original;
        const { status } = error.response ?? {};

        // Повтор команд безопасен только с тем же ключом повторяемости и в той же сессии.
        if (
            status === 503 &&
            !original._skipUnavailableRetry &&
            ['post', 'put', 'patch', 'delete'].includes(method) &&
            original.headers.get('Idempotency-Key') &&
            retries < 2 &&
            original._sessionGeneration === sessionGeneration
        ) {
            original._unavailableRetries = retries + 1;
            await retryDelay(500 * original._unavailableRetries, original.signal);
            return http(original);
        }

        if (status === 401 && !original._retry && authService.isAuthenticated()) {
            original._retry = true;

            try {
                const token = await authService.refreshAccessToken();
                original.headers.Authorization = `Bearer ${token}`;

                return http(original);
            } catch {
                await expireSession(original);

                return Promise.reject(error);
            }
        }
        return Promise.reject(error);
    },
);
