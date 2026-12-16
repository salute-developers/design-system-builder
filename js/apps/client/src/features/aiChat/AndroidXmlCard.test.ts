import { runInNewContext } from 'node:vm';
import { fireEvent, waitFor, within } from '@testing-library/dom';
import { expect, it, vi } from 'vitest';
import template from './card.html?raw';

type Args = Record<string, string>;
type Call = { name: string; arguments: Args };
type Packet = { id?: number; method?: string; params?: unknown; result?: unknown };

async function mountCard(handle: (call: Call) => unknown, tokenFormat?: string, preview?: object) {
    const doc = document;
    doc.body.innerHTML = template;
    const context = { designSystemId: 'my-ds', version: '2.0.0' };
    const writeText = vi.fn();
    let initialized = false;
    const host = { postMessage: (packet: Packet) => {
        if (packet.method === 'ui/notifications/initialized') initialized = true;
        if (!packet.id) return;
        queueMicrotask(() => {
            const result = packet.method === 'tools/call'
                ? { content: [{ type: 'text', text: JSON.stringify({ context, data: handle(packet.params as Call) }) }] }
                : { hostContext: { theme: 'dark' } };
            deliver({ id: packet.id, result });
        });
    } };
    const frame = {
        document: doc, parent: host, navigator: { clipboard: { writeText } },
        CSS: { supports: () => false }, window: new EventTarget(),
    };
    function deliver(packet: Packet) {
        // Cursor delivers messages from its host bridge to window message listeners.
        frame.window.dispatchEvent(Object.assign(new Event('message'), {
            source: host, origin: 'https://host.test', data: { jsonrpc: '2.0', ...packet },
        }));
    }
    const script = doc.querySelector('script[type="module"]')!.textContent;
    await runInNewContext('(async () => {' + script + '})()', frame);
    expect(initialized).toBe(true);
    deliver({ method: 'ui/notifications/tool-input', params: { arguments: { tokenFormat } } });
    deliver({ method: 'ui/notifications/tool-result', params: { structuredContent: {
        operation: 'component_config_get', preview, payload: { context, data: { propertyValues: [
            { propertyName: 'shape', tokenName: 'round.m' }, { propertyName: 'labelStyle', value: 'body.m.bold' },
        ] } },
    } } });
    return { ui: within(doc.body), writeText };
}

it('copies the exact XML resources of the selected design-system release', async () => {
    const refs: Record<string, string> = {
        'tokens.round.m': '?attr/myShape', 'tokens.screen-s.body.m.bold': '@style/MyTheme.BodyM',
    };
    const { ui, writeText } = await mountCard(({ name, arguments: args }) => {
        expect(args.platform).toBe('android-view');
        if (name === 'documentation_publications_list') {
            expect(args.version).toBe('2.0.0');
            return { items: [{ publicationId: 'release', version: '2.0.0' }] };
        }
        expect(args.publicationId).toBe('release');
        const subject = args.subject ?? args.bindingId;
        const binding = { id: subject, kind: 'token', subject, platform: args.platform };
        if (name === 'code_binding_search') return { items: [binding] };
        expect(name).toBe('code_binding_get');
        return { ...binding, platformPayload: { themeReference: refs[subject] } };
    }, 'xml');
    expect(ui.queryByRole('combobox')).toBeNull();
    for (const [label, ref] of [['shape', '?attr/myShape'], ['labelStyle', '@style/MyTheme.BodyM']]) {
        await waitFor(() => expect(ui.getByText(ref)).toBeTruthy());
        fireEvent.click(ui.getByRole('button', { name: 'Копировать ' + label }));
        expect(writeText).toHaveBeenLastCalledWith(ref);
    }
    expect(ui.queryByText(/sdds.serv/)).toBeNull();
});

it('requires explicit selection of the example SDK for an unpublished theme', async () => {
    const { ui, writeText } = await mountCard(() => ({ items: [] }));
    fireEvent.change(ui.getByRole('combobox'), { target: { value: 'xml' } });
    const example = await ui.findByRole('button', { name: 'Показать пример из sdds.serv' });
    expect(ui.queryByText('?serv_shapeRoundM')).toBeNull();
    expect(ui.queryByRole('button', { name: 'Копировать shape' })).toBeNull();
    fireEvent.click(example);
    fireEvent.click(ui.getByRole('button', { name: 'Копировать shape' }));
    expect(writeText).toHaveBeenLastCalledWith('?serv_shapeRoundM');
    fireEvent.click(ui.getByRole('button', { name: 'Копировать labelStyle' }));
    expect(writeText).toHaveBeenLastCalledWith('@style/Serv.Sdds.TextAppearance.BodyMBold');
    fireEvent.change(ui.getByRole('combobox'), { target: { value: 'kotlin' } });
    expect(ui.getByText('shapes.roundM')).toBeTruthy();
});

it('shows copyable Swift names immediately for an iOS request', async () => {
    const { ui, writeText } = await mountCard(() => { throw Error('Unexpected XML lookup'); }, 'swift');
    expect(ui.queryByRole('combobox')).toBeNull();
    for (const [property, name] of [['shape', 'ShapeToken.roundM'], ['labelStyle', 'AdaptiveTypographyToken.bodyMBold']]) {
        expect(ui.getByText(name)).toBeTruthy();
        fireEvent.click(ui.getByRole('button', { name: 'Копировать ' + property }));
        expect(writeText).toHaveBeenLastCalledWith(name);
    }
});

it('applies the portal theme and copies Swift references without a platform picker', async () => {
    const { ui, writeText } = await mountCard(() => ({}), 'swift');
    expect(document.documentElement.dataset.theme).toBe('dark');
    expect(ui.queryByRole('combobox')).toBeNull();
    for (const [label, ref] of [['shape', 'ShapeToken.roundM'], ['labelStyle', 'AdaptiveTypographyToken.bodyMBold']]) {
        fireEvent.click(ui.getByRole('button', { name: 'Копировать ' + label }));
        expect(writeText).toHaveBeenLastCalledWith(ref);
    }
});

it('keeps the button and explains missing typography when the label token has no web value', async () => {
    const { ui } = await mountCard(() => ({}), 'swift', {
        title: 'Button M',
        rows: [{ name: 'height', value: 48 }, { name: 'labelStyle', states: [] }],
    });
    expect(ui.getByRole('button', { name: 'Button' })).toBeTruthy();
    expect(ui.getByText(/стиля подписи.*body.m.bold/i)).toBeTruthy();
    expect(ui.getByText('AdaptiveTypographyToken.bodyMBold')).toBeTruthy();
});
