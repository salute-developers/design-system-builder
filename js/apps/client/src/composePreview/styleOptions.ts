import { useEffect, useMemo, useState } from 'react';

import { useComposePreviewHost } from './ComposePreviewHost';
import type { ComponentAPI } from '../controllers/componentBuilder/type';

/** Допустимые значения из API-метаданных того же архива, что рисует Compose-превью. */
export type ComposeStyleOptions = Record<string, Record<string, string[]>>;

export const parseComposeStyleOptions = (value: unknown): ComposeStyleOptions => {
    if (!Array.isArray(value)) throw new Error('Compose API metadata must be an array');
    type ComponentMeta = {
        componentName: string;
        params: Array<{
            type: string;
            id: string;
            values?: Array<{ name: string; configName?: string }>;
        }>;
    };
    return Object.fromEntries(
        (value as ComponentMeta[]).map((component) => {
            const properties = new Map<string, string[]>();
            for (const param of component.params.filter((item) => item.type === 'value' && item.values?.length)) {
                const names = param.values!.map((entry) => entry.configName || entry.name);
                properties.set(param.id, [...new Set([...(properties.get(param.id) ?? []), ...names])]);
            }
            return [component.componentName, Object.fromEntries(properties)];
        }),
    );
};

const cache = new Map<string, Promise<ComposeStyleOptions>>();
const loadOptions = async (pluginUrl: string) => {
    const existing = cache.get(pluginUrl);
    if (existing) return existing;
    const loading = fetch(new URL('api-meta.json', pluginUrl.endsWith('/') ? pluginUrl : `${pluginUrl}/`))
        .then((response) => {
            if (!response.ok) throw new Error(`Compose API metadata: HTTP ${response.status}`);
            return response.json();
        })
        .then(parseComposeStyleOptions)
        .catch((error: unknown) => {
            cache.delete(pluginUrl);
            throw error;
        });
    cache.set(pluginUrl, loading);
    return loading;
};

/** Дополняет API инспектора перечислениями выбранного Compose-плагина; старые плагины сохраняют текстовый ввод. */
export const useComposeStyleApi = (api: ComponentAPI[], componentName: string, compose: boolean): ComponentAPI[] => {
    const pluginUrl = useComposePreviewHost()?.pluginUrl;
    const [loaded, setLoaded] = useState<{ url: string; options: ComposeStyleOptions }>();
    useEffect(() => {
        if (!compose || !pluginUrl) return;
        let cancelled = false;
        void loadOptions(pluginUrl)
            .then((options) => {
                if (!cancelled) setLoaded({ url: pluginUrl, options });
            })
            .catch(() => {
                /* Архивы без API-метаданных продолжают работать. */
            });
        return () => {
            cancelled = true;
        };
    }, [compose, pluginUrl]);
    const options = compose && loaded?.url === pluginUrl ? loaded?.options[componentName] : undefined;
    return useMemo(
        () => api.map((property) => ({ ...property, valueOptions: options?.[property.name] })),
        [api, options],
    );
};
