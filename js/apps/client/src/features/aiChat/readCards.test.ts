import { createElement } from 'react';
import { render, waitFor } from '@testing-library/react';
import { McpReadCard } from './McpReadCard';
import { afterEach, expect, it, vi } from 'vitest';
import type { AiChatMessage } from '../../api/aiChat';
import { http } from '../../api/http';
import { tokenRepository } from '../../api/tokenRepository';
import { readCards } from './readCards';
import { readCardPreview } from './readCardPreview';

const propertyValues = [
    { propertyName: 'shape', tokenName: 'round.m', tokenId: 'shape', states: [] },
    { propertyName: 'labelStyle', value: 'body.m.bold', states: [] },
];
const selectedValueIds = ['m', 'rounded', 'default'];
const payload = { appearanceId: 'button', selectedValueIds, propertyValues };
const operation = 'component_config_get';
const question: AiChatMessage = {
    role: 'user',
    text: 'Покажи имена токенов формы и типографики Button размера M в формате Swift',
};
function config(id: string, data = payload, args = {}): AiChatMessage[] {
    return [
        { role: 'assistant', toolCalls: [{ id, name: operation, arguments: args }] },
        { role: 'tool', toolResult: { callId: id, name: operation, content: JSON.stringify(data), isError: false } },
    ];
}

it('keeps one Swift card per configuration in the last turn, regardless of order', () => {
    const messages = [
        question,
        ...config('old'),
        question,
        ...config('a'),
        ...config('b', {
            ...payload,
            propertyValues: [...propertyValues].reverse(),
            selectedValueIds: [...selectedValueIds].reverse(),
        }),
        ...config('c', { ...payload, selectedValueIds: ['s'] }),
        ...config('d', payload, { tokenFormat: 'raw' }),
    ];
    const cards = readCards(messages, 'turn', 'theme');
    expect(cards.map((item) => item.card.args.tokenFormat)).toEqual(['swift', 'swift', 'raw']);
    expect(cards[0].card.tenantId).toBe('theme');
    expect(
        readCards([{ role: 'user', text: 'Swift и XML' }, ...config('a')], 'next')[0].card.args.tokenFormat,
    ).toBeUndefined();
});

it('prefers the complete preview when the same values came from a partial selection', () => {
    const partial = config('size', { ...payload, selectedValueIds: ['m'] });
    const full = config('complete');
    for (const turn of [
        [...partial, ...full],
        [...full, ...partial],
    ]) {
        const cards = readCards([question, ...turn], 'turn');
        expect(cards.map((item) => item.card.payload)).toEqual([payload]);
    }
});

it('keeps distinct selections and other cards in call order when a partial match is superseded', () => {
    const list: AiChatMessage = {
        role: 'tool',
        toolResult: { callId: 'list', name: 'tokens_list', content: '{"items":[]}', isError: false },
    };
    const cards = readCards(
        [
            question,
            ...config('partial', { ...payload, selectedValueIds: ['m'] }),
            list,
            ...config('small', { ...payload, selectedValueIds: ['s'] }),
            ...config('complete'),
            ...config('duplicate'),
            ...config('different', { ...payload, selectedValueIds: ['m', 'square'] }),
        ],
        'turn',
    );
    expect(cards.map((item) => item.id)).toEqual([
        'card-turn-list',
        'card-turn-small',
        'card-turn-complete',
        'card-turn-different',
    ]);
});

afterEach(() => vi.restoreAllMocks());

const preview = (tenantId?: string) =>
    readCardPreview(
        {
            operation,
            payload,
            tenantId,
            args: { propertyNames: ['shape', 'labelStyle'] },
        },
        'p',
        'ds',
        new AbortController().signal,
    );

it.each(['screen-s.body.m.bold', 'screen-l.body.m.bold', 'body.m.bold'])(
    'resolves %s for the selected Button without widening the requested property list',
    async (name) => {
        const get = vi.spyOn(http, 'get').mockImplementation(async (url) => {
            if (url.endsWith('/components')) return { data: [{ id: 'b', name: 'Button', platform: 'web' }] };
            if (url.endsWith('/editor-model'))
                return {
                    data: {
                        appearance: { id: 'button', designSystemId: 'ds', componentId: 'b' },
                        axes: selectedValueIds.map((id, i) => ({
                            values: [{ id, name: ['M', 'Rounded', 'Default'][i] }],
                        })),
                    },
                };
            if (url.endsWith('/resolved-properties'))
                return {
                    data: {
                        ...payload,
                        propertyValues: [...propertyValues, { propertyName: 'height', states: [], value: '48' }],
                    },
                };
            if (url.endsWith('/tokens'))
                return {
                    data: [
                        { id: 'other', name: 'screen-s.header.m.bold' },
                        { id: 'body', name },
                    ],
                };
            throw new Error(url);
        });
        vi.spyOn(tokenRepository, 'loadValuesByTenant').mockResolvedValue(
            new Map([
                [
                    'theme',
                    [
                        { tokenId: 'shape', mode: null, platform: 'web', value: [12] },
                        { tokenId: 'body', mode: null, platform: 'web', value: { fontSize: 16 } },
                    ],
                ],
            ]),
        );
        const result = await preview('theme');
        expect(result).toMatchObject({
            title: 'Button · M · Rounded · Default',
            rows: [
                { name: 'shape', value: 12 },
                { name: 'labelStyle', value: { fontSize: 16 } },
                { name: 'height', value: '48' },
            ],
        });
        const read = get.mock.calls.find(([url]) => url.endsWith('/resolved-properties'));
        expect(read?.[1]?.params.getAll('selectedValueId')).toEqual(selectedValueIds);
        const lookup = get.mock.calls.find(([url]) => url.endsWith('/tokens'));
        expect(lookup?.[1]?.params).toMatchObject({ type: 'typography', query: 'body.m.bold' });
        expect(propertyValues).toHaveLength(2);
    },
);

it('explains unavailable preview and preserves the card when reads fail', async () => {
    expect((await preview()).reason).toMatch(/тему/);
    vi.spyOn(http, 'get').mockRejectedValue(new Error('network'));
    expect((await preview('theme')).reason).toMatch(/загрузить/);
});

it('sends host theme, explicit format and preview in the actual frame protocol', async () => {
    const card = readCards([question, ...config('a')], 'turn', 'theme')[0].card;
    vi.spyOn(http, 'get').mockImplementation(async (url) => ({
        data: url.endsWith('/components')
            ? [{ id: 'b', name: 'Button', platform: 'web' }]
            : {
                  appearance: { id: 'button', designSystemId: 'ds', componentId: 'b' },
                  axes: [{ values: selectedValueIds.map((id) => ({ id, name: id })) }],
              },
    }));
    card.payload = { ...payload, propertyValues: [{ propertyName: 'height', value: '48', states: [] }] };
    const view = render(createElement(McpReadCard, { projectId: 'p', designSystemId: 'ds', card }));
    const frame = view.getByTitle('Карточка DS Builder') as HTMLIFrameElement;
    const source = frame.contentWindow!;
    const send = vi.spyOn(source, 'postMessage').mockImplementation(() => {});
    const receive = (method: string, params = {}) =>
        window.dispatchEvent(
            new MessageEvent('message', {
                source,
                data: { jsonrpc: '2.0', method, params },
            }),
        );
    receive('ui/initialize');
    receive('ui/notifications/initialized');
    await waitFor(() => expect(send).toHaveBeenCalledTimes(3));
    expect(send.mock.calls.map(([packet]) => packet)).toMatchObject([
        { result: { hostContext: { theme: 'dark' } } },
        { method: 'ui/notifications/tool-input', params: { arguments: { tokenFormat: 'swift' } } },
        {
            method: 'ui/notifications/tool-result',
            params: {
                structuredContent: {
                    preview: { rows: [{ name: 'height', value: '48' }] },
                },
            },
        },
    ]);
    receive('ui/notifications/size-changed', { height: 525 });
    expect(frame.style.height).toBe('525px');
    view.unmount();
});
