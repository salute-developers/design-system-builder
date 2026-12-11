import { getDsReadBoundary, subscribeDsReadBoundary } from '../api/dsReadBoundary';
import { useEffect, useState, useSyncExternalStore } from 'react';
import { useLocation } from 'react-router-dom';
import { isAxiosError } from 'axios';
import { http } from '../api/http';
import { apiRoot } from '../api/editorHttp';
import type { Parameters } from '../types';
import type { CoreRelease } from '../api/coreCompatibilityRepository';
import { getComposePreviewPluginOverride, getWebPreviewPluginOverride } from './config';

/** Выбирает сборку по DS/version; запоздалый ответ другого контекста не попадает в хост. */
export const useCorePreview = (platform: 'web' | 'compose', parameters?: Partial<Parameters>, enabled = true) => {
    const location = useLocation();
    const projectId = parameters?.projectId;
    const designSystemId = parameters?.designSystemId;
    const boundary = useSyncExternalStore(subscribeDsReadBoundary, () =>
        projectId && designSystemId ? getDsReadBoundary(projectId, designSystemId) : undefined,
    );
    // На новом входе публичный адрес без версии может уже указывать на другую публикацию.
    const [entry, setEntry] = useState({ projectId, designSystemId, boundary });
    if (entry.projectId !== projectId || entry.designSystemId !== designSystemId) {
        setEntry({ projectId, designSystemId, boundary });
    }
    const search = new URLSearchParams(location.search);
    const requestedVersion = search.get('version') ?? undefined;
    const explicitId = search.get('versionId') ?? undefined;
    const override = platform === 'compose' ? getComposePreviewPluginOverride() : getWebPreviewPluginOverride();
    // Корневой GET разрешает как номер версии, так и вход без селектора (черновик или публичная версия).
    // Ждём именно его ответа, а не окончания загрузки темы и каталога компонентов.
    const matchingBoundary =
        boundary && (requestedVersion ? requestedVersion === boundary.version : !boundary.requiresVersionSelector);
    const resolvingVersion =
        platform === 'compose' && !explicitId && (!matchingBoundary || boundary === entry.boundary);
    const versionId = explicitId ?? boundary?.versionId;
    const key = JSON.stringify([platform, projectId, designSystemId, versionId, resolvingVersion, enabled]);
    const [state, setState] = useState<{
        key: string;
        pluginUrl?: string;
        coreRelease?: CoreRelease;
        buildId?: string;
        error?: string;
        developmentOverride?: boolean;
        loading?: boolean;
    }>({ key: '' });
    useEffect(() => {
        if (resolvingVersion || !enabled || override || !projectId || !designSystemId) return;
        let controller: AbortController | undefined;
        const read = () => {
            controller?.abort();
            const attempt = new AbortController();
            controller = attempt;
            void http
                .get<{ pluginUrl: string; coreRelease: CoreRelease; buildId: string }>(
                    `${apiRoot(projectId, designSystemId)}/preview/${platform}`,
                    { params: { versionId }, signal: attempt.signal },
                )
                .then(({ data }) => {
                    if (!attempt.signal.aborted) setState({ key, ...data, loading: false });
                })
                .catch((error: unknown) => {
                    if (!attempt.signal.aborted)
                        setState({
                            key,
                            loading: false,
                            error:
                                isAxiosError(error) && error.response?.status === 404
                                    ? 'Для выбранного Core пока нет preview'
                                    : 'Не удалось загрузить preview',
                        });
                });
        };
        read();
        const timer = window.setInterval(read, 30_000);
        window.addEventListener('focus', read);
        return () => {
            controller?.abort();
            window.clearInterval(timer);
            window.removeEventListener('focus', read);
        };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [key, override]);
    if (resolvingVersion) return { key, loading: enabled };
    if (override) return { pluginUrl: override, key, developmentOverride: true };
    return state.key === key ? state : { key, loading: enabled };
};
