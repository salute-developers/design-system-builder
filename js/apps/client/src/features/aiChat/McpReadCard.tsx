import { useEffect, useRef } from 'react';
import template from './card.html?raw';
import { readCardTool } from './readCardTool';
import type { ReadCard } from './readCards';
import { readCardPreview } from './readCardPreview';

export function McpReadCard({
    card,
    projectId,
    designSystemId,
}: {
    card: ReadCard;
    projectId: string;
    designSystemId: string;
}) {
    const frame = useRef<HTMLIFrameElement>(null);
    useEffect(() => {
        const controller = new AbortController();
        let initialized = false;
        const send = (packet: object) => frame.current?.contentWindow?.postMessage({ jsonrpc: '2.0', ...packet }, '*');
        const receive = async (event: MessageEvent) => {
            if (!frame.current || event.source !== frame.current.contentWindow || event.data?.jsonrpc !== '2.0') return;
            const { id, method, params } = event.data;
            if (method === 'ui/initialize') {
                send({
                    id,
                    result: {
                        protocolVersion: '2026-01-26',
                        hostInfo: { name: 'DS Builder', version: '1' },
                        hostCapabilities: {},
                        hostContext: { theme: 'dark' },
                    },
                });
            } else if (method === 'ui/notifications/initialized' && !initialized) {
                initialized = true;
                send({ method: 'ui/notifications/tool-input', params: { arguments: card.args } });
                const { operation, payload, args } = card;
                const preview =
                    operation === 'component_config_get'
                        ? await readCardPreview(card, projectId, designSystemId, controller.signal)
                        : undefined;
                if (!controller.signal.aborted) {
                    send({
                        method: 'ui/notifications/tool-result',
                        params: { structuredContent: { operation, payload, args, preview } },
                    });
                }
            } else if (method === 'ui/notifications/size-changed' && Number.isFinite(params?.height)) {
                frame.current.style.height = Math.min(960, Math.max(100, Math.ceil(params.height))) + 'px';
            } else if (method === 'tools/call') {
                try {
                    const payload = await readCardTool({
                        projectId,
                        designSystemId,
                        name: params.name,
                        args: params.arguments,
                        listFilters: card.args,
                        signal: controller.signal,
                    });
                    if (!controller.signal.aborted)
                        send({ id, result: { structuredContent: { operation: params.name, payload } } });
                } catch {
                    if (!controller.signal.aborted)
                        send({ id, error: { code: -32000, message: 'Не удалось прочитать данные' } });
                }
            }
        };
        window.addEventListener('message', receive);
        if (frame.current) {
            frame.current.style.height = '320px';
            frame.current.srcdoc = template;
        }
        return () => {
            controller.abort();
            window.removeEventListener('message', receive);
        };
    }, [card, projectId, designSystemId]);
    return (
        <iframe
            ref={frame}
            sandbox="allow-scripts"
            title="Карточка DS Builder"
            style={{ width: '100%', border: 0, display: 'block' }}
        />
    );
}
