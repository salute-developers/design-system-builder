import { useEffect, useRef } from 'react';
import template from './card.html?raw';
import { readCardTool } from './readCardTool';

export type ReadCard = { operation: string; payload: object; args: Record<string, unknown> };

export function McpReadCard({ card, projectId, designSystemId }: {
    card: ReadCard;
    projectId: string;
    designSystemId: string;
}) {
    const frame = useRef<HTMLIFrameElement>(null);
    useEffect(() => {
        const controller = new AbortController();
        const send = (packet: object) => frame.current?.contentWindow?.postMessage({ jsonrpc: '2.0', ...packet }, '*');
        const receive = async (event: MessageEvent) => {
            if (!frame.current || event.source !== frame.current.contentWindow || event.data?.jsonrpc !== '2.0') return;
            const { id, method, params } = event.data;
            if (method === 'ui/initialize') {
                send({ id, result: { protocolVersion: '2026-01-26', hostInfo: { name: 'DS Builder', version: '1' }, hostCapabilities: {} } });
            } else if (method === 'ui/notifications/initialized') {
                send({ method: 'ui/notifications/tool-input', params: { arguments: card.args } });
                send({ method: 'ui/notifications/tool-result', params: { structuredContent: card } });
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
                    if (!controller.signal.aborted) send({ id, result: { structuredContent: { operation: params.name, payload } } });
                } catch {
                    if (!controller.signal.aborted) send({ id, error: { code: -32000, message: 'Не удалось прочитать данные' } });
                }
            }
        };
        window.addEventListener('message', receive);
        if (frame.current) frame.current.srcdoc = template;
        return () => { controller.abort(); window.removeEventListener('message', receive); };
    }, [card, projectId, designSystemId]);
    return <iframe ref={frame} sandbox="allow-scripts" title="Карточка DS Builder" style={{ width:'100%', height:320, border:0 }} />;
}
