import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AxiosError, type AxiosResponse } from 'axios';

const mocks = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), reset: () => {} }));
vi.mock('./http', () => ({ http: { get: mocks.get, post: mocks.post } }));
vi.mock('./authService', () => ({
    authService: {
        getCurrentUser: () => ({ id: 'user' }),
        onSessionReset: (listener: () => void) => {
            mocks.reset = listener;
        },
    },
}));
import { readEditor, invalidateEditorReads } from './editorReads';
import { getDsReadBoundary } from './dsReadBoundary';
const response = { data: [1] } as AxiosResponse;
const deferred = () => {
    let resolve!: (value: AxiosResponse) => void;
    const promise = new Promise<AxiosResponse>((done) => {
        resolve = done;
    });
    return { promise, resolve };
};

beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(0);
    mocks.reset();
    mocks.get.mockReset().mockResolvedValue(response);
    mocks.post.mockReset().mockResolvedValue(response);
});
afterEach(() => {
    mocks.reset();
    vi.useRealTimers();
});

describe('чтения редактора', () => {
    it('переиспользует только явно кешируемую мету до TTL, а не до каждой записи токена', async () => {
        const first = readEditor('/meta', { params: { b: 2, a: 1 } }, undefined, 300_000);
        await vi.runAllTimersAsync();
        await first;
        invalidateEditorReads();
        await readEditor('/meta', { params: { a: 1, b: 2 } }, undefined, 300_000);
        expect(mocks.get).toHaveBeenCalledOnce();
        await vi.advanceTimersByTimeAsync(300_001);
        expect(mocks.get).toHaveBeenCalledOnce();
        const expired = readEditor('/meta', { params: { b: 2, a: 1 } }, undefined, 300_000);
        await vi.runAllTimersAsync();
        await expired;
        expect(mocks.get).toHaveBeenCalledTimes(2);
    });

    it('различает тела кешируемых POST-чтений и очищает ответы при смене сессии', async () => {
        const first = readEditor('/export', {}, { component: 'Card' }, 300_000);
        await vi.runAllTimersAsync();
        await first;
        await readEditor('/export', {}, { component: 'Card' }, 300_000);
        const other = readEditor('/export', {}, { component: 'Accordion' }, 300_000);
        await vi.runAllTimersAsync();
        await other;
        expect(mocks.post).toHaveBeenCalledTimes(2);
        mocks.reset();
        const nextSession = readEditor('/export', {}, { component: 'Card' }, 300_000);
        await vi.runAllTimersAsync();
        await nextSession;
        expect(mocks.post).toHaveBeenCalledTimes(3);
    });

    it('объединяет одновременные запросы, но не кеширует готовый ответ', async () => {
        const a = readEditor('/tokens');
        const b = readEditor('/tokens');
        await vi.runAllTimersAsync();
        expect(await a).toEqual(response);
        expect(await b).toEqual(response);
        expect(mocks.get).toHaveBeenCalledTimes(1);
        const next = readEditor('/tokens');
        await vi.runAllTimersAsync();
        await next;
        expect(mocks.get).toHaveBeenCalledTimes(2);
    });
    it('разделяет историю, проекты и экспорт разных платформ', async () => {
        const calls = [
            readEditor('/p1/tokens'),
            readEditor('/p2/tokens'),
            readEditor('/p1/tokens', { params: { versionId: 'v1' } }),
            readEditor('/export', {}, { platform: 'web' }),
            readEditor('/export', {}, { platform: 'ios' }),
        ];
        await vi.runAllTimersAsync();
        await Promise.all(calls);
        expect(mocks.get).toHaveBeenCalledTimes(3);
        expect(mocks.post).toHaveBeenCalledTimes(2);
    });
    it('сохранение одного проекта не сбрасывает свежие данные другого', async () => {
        const a = '/api/projects/p1/design-systems/ds1';
        const b = '/api/projects/p2/design-systems/ds2';
        const first = Promise.all([readEditor(a, {}, undefined, 30_000), readEditor(b, {}, undefined, 30_000)]);
        await vi.runAllTimersAsync();
        await first;
        invalidateEditorReads({ projectId: 'p1' });
        const second = Promise.all([readEditor(a, {}, undefined, 30_000), readEditor(b, {}, undefined, 30_000)]);
        await vi.runAllTimersAsync();
        await second;
        expect(mocks.get.mock.calls.map((call) => call[0])).toEqual([a, b, a]);
    });
    it.each([undefined, { projectId: 'p1' }])(
        'сбрасывает список систем без завершающего слэша (%j)',
        async (context) => {
            const a = '/api/projects/p1/design-systems';
            const b = '/api/projects/p2/design-systems';
            const unrelated = '/api/projects/p1/design-systems-extra';
            const read = () => Promise.all([a, b, unrelated].map((url) => readEditor(url, {}, undefined, 30_000)));
            const first = read();
            await vi.runAllTimersAsync();
            await first;
            invalidateEditorReads(context);
            const next = read();
            await vi.runAllTimersAsync();
            await next;
            expect(mocks.get.mock.calls.map((call) => call[0])).toEqual(
                context ? [a, b, unrelated, a] : [a, b, unrelated, a, b],
            );
        },
    );
    it('отмена одного владельца не прерывает другого', async () => {
        const remote = deferred();
        mocks.get.mockReturnValue(remote.promise);
        const controller = new AbortController();
        const first = readEditor('/tokens', { signal: controller.signal }).catch((error) => error);
        const second = readEditor('/tokens');
        await vi.runAllTimersAsync();
        controller.abort();
        expect((await first).code).toBe('ERR_CANCELED');
        expect(mocks.get.mock.calls[0][1].signal.aborted).toBe(false);
        remote.resolve(response);
        expect(await second).toEqual(response);
    });
    it('отмена всех владельцев удаляет ожидающий запрос', async () => {
        const controller = new AbortController();
        const request = readEditor('/tokens', { signal: controller.signal }).catch((error) => error);
        controller.abort();
        await vi.runAllTimersAsync();
        expect((await request).code).toBe('ERR_CANCELED');
        expect(mocks.get).not.toHaveBeenCalled();
    });
    it('после записи не присоединяется к чтению старого состояния', async () => {
        const remote = deferred();
        mocks.get.mockReturnValueOnce(remote.promise);
        const old = readEditor('/tokens');
        await vi.runAllTimersAsync();
        invalidateEditorReads();
        const fresh = readEditor('/tokens');
        await vi.runAllTimersAsync();
        expect(await fresh).toEqual(response);
        expect(mocks.get).toHaveBeenCalledTimes(2);
        remote.resolve({ data: [0] } as AxiosResponse);
        expect((await old).data).toEqual([0]);
    });
    it('не выпускает ответы предыдущей сессии после выхода', async () => {
        const remote = deferred();
        mocks.get.mockReturnValueOnce(remote.promise);
        const request = readEditor('/tokens').catch((error) => error);
        await vi.runAllTimersAsync();
        mocks.reset();
        remote.resolve(response);
        expect((await request).code).toBe('ERR_CANCELED');
    });
    it('не растягивает начальные 14 чтений на интервалы 125 мс', async () => {
        const starts: number[] = [];
        mocks.get.mockImplementation(() => {
            starts.push(Date.now());
            return response;
        });
        const requests = Array.from({ length: 14 }, (_, i) => readEditor('/tokens/' + i));
        await vi.runAllTimersAsync();
        await Promise.all(requests);
        expect(starts).toHaveLength(14);
        expect(Math.max(...starts)).toBeLessThan(125);
    });
    it('удерживает максимум четыре чтения и отдаёт свободное место данным раздела', async () => {
        const remote = deferred();
        mocks.get.mockReturnValue(remote.promise);
        const first = Array.from({ length: 4 }, (_, i) => readEditor('/active/' + i));
        await vi.advanceTimersByTimeAsync(0);
        const journal = readEditor('/api/projects/p/design-systems/d/changes/summary');
        const values = readEditor('/api/projects/p/design-systems/d/tenants/t/token-values');
        await vi.advanceTimersByTimeAsync(10);
        expect(mocks.get).toHaveBeenCalledTimes(4);
        remote.resolve(response);
        await vi.runAllTimersAsync();
        await Promise.all([...first, journal, values]);
        expect(mocks.get.mock.calls.slice(4).map((call) => call[0])).toEqual([
            '/api/projects/p/design-systems/d/tenants/t/token-values',
            '/api/projects/p/design-systems/d/changes/summary',
        ]);
    });
    it('поднимает приоритет старого фонового чтения при непрерывном потоке основных', async () => {
        const remote = deferred();
        mocks.get.mockReturnValue(remote.promise);
        const first = Array.from({ length: 4 }, (_, i) => readEditor('/occupied/' + i));
        // Удерживаем все четыре места, пока фон и новые основные чтения ждут.
        await vi.advanceTimersByTimeAsync(0);
        const journal = readEditor('/api/projects/p/design-systems/d/changes/summary');
        const foreground = Array.from({ length: 20 }, (_, i) => readEditor('/foreground/' + i));
        await vi.advanceTimersByTimeAsync(1_000);
        mocks.get.mockReturnValue(response);
        remote.resolve(response);
        await vi.runAllTimersAsync();
        await Promise.all([...first, journal, ...foreground]);
        expect(mocks.get.mock.calls[4][0]).toBe('/api/projects/p/design-systems/d/changes/summary');
    });

    it('сохраняет ограничение постоянного потока после начального запаса', async () => {
        const starts: number[] = [];
        mocks.get.mockImplementation(() => {
            starts.push(Date.now());
            return response;
        });
        const requests = Array.from({ length: 24 }, (_, i) => readEditor('/stream/' + i));
        await vi.runAllTimersAsync();
        await Promise.all(requests);
        expect(starts[15]).toBeLessThan(125);
        expect(starts[23]).toBeGreaterThanOrEqual(1000);
    });
    it('отменённый всплеск не оставляет длинную очередь для следующего контекста', async () => {
        const controller = new AbortController();
        const old = Array.from({ length: 100 }, (_, i) =>
            readEditor('/old/' + i, { signal: controller.signal }).catch((error) => error),
        );
        controller.abort();
        await vi.advanceTimersByTimeAsync(0);
        const fresh = readEditor('/new');
        await vi.advanceTimersByTimeAsync(126);
        expect(await fresh).toEqual(response);
        await Promise.all(old);
        expect(mocks.get.mock.calls.map((call) => call[0])).toEqual(['/new']);
    });
    it('ограниченно повторяет только временные отказы чтения', async () => {
        const unavailable = new AxiosError('busy', undefined, undefined, undefined, { status: 503 } as AxiosResponse);
        mocks.get.mockRejectedValue(unavailable);
        const request = readEditor('/tokens').catch((error) => error);
        await vi.runAllTimersAsync();
        expect(await request).toBe(unavailable);
        expect(mocks.get).toHaveBeenCalledTimes(3);
        mocks.get
            .mockReset()
            .mockRejectedValue(
                new AxiosError('denied', undefined, undefined, undefined, { status: 403 } as AxiosResponse),
            );
        const forbidden = readEditor('/tokens').catch((error) => error);
        await vi.runAllTimersAsync();
        await forbidden;
        expect(mocks.get).toHaveBeenCalledTimes(1);
    });
});

describe('публичная опубликованная граница', () => {
    const root = '/api/projects/project/design-systems/system';
    const versionId = '550e8400-e29b-41d4-a716-446655440001';
    const boundary = { designSystemId: 'system', version: '1.0.0', versionId, accessMode: 'public' };
    const published = (selected = boundary) =>
        ({
            data: {},
            headers: { 'cache-control': 'no-store', 'x-ds-read-context': JSON.stringify(selected) },
        }) as AxiosResponse;

    it('pins dependent reads and rejects a response from another publication', async () => {
        mocks.get.mockResolvedValue(published());
        const first = readEditor(root);
        await vi.runAllTimersAsync();
        await first;
        expect(getDsReadBoundary('project', 'system')).toEqual(boundary);
        mocks.get.mockResolvedValue(published({ ...boundary, version: '2.0.0', versionId: 'other' }));
        const wrong = readEditor(`${root}/tokens`);
        const rejected = expect(wrong).rejects.toThrow('DS_READ_CONTEXT_MISMATCH');
        await vi.runAllTimersAsync();
        await rejected;
        expect(mocks.get.mock.calls[1][1].params).toEqual({ versionId });
    });

    it('does not cache a public response even when a caller requests freshness', async () => {
        mocks.get.mockResolvedValue(published());
        for (let index = 0; index < 2; index++) {
            const read = readEditor(root, {}, undefined, 300_000);
            await vi.runAllTimersAsync();
            await read;
        }
        expect(mocks.get).toHaveBeenCalledTimes(2);
    });

    it.each([
        ['components/compose-Accordion', true],
        ['components/compose-Accordion?version=2.0.0', false],
    ])('проверяет контекст незавершённого чтения при переходе в %s', async (section, sameVersion) => {
        const previousLocation = window.location.href;
        const editor = '/dev/design-system-builder/client/projects/project/design-systems/system/themes/main/';
        try {
            window.history.replaceState({}, '', editor + 'colors');
            const pending = deferred();
            mocks.get.mockReturnValue(pending.promise);
            const read = readEditor(root);
            await vi.runAllTimersAsync();
            window.history.replaceState({}, '', editor + section);
            pending.resolve(published());
            await read;
            expect(getDsReadBoundary('project', 'system')?.versionId).toBe(sameVersion ? versionId : undefined);
        } finally {
            window.history.replaceState({}, '', previousLocation);
        }
    });

    it.each([true, false])('учитывает потребителя новой темы, пока его чтение активно: %s', async (active) => {
        const previousLocation = window.location.href;
        const editor = '/projects/project/design-systems/system/themes/';
        const consumer = new AbortController();
        const pending = deferred();
        mocks.get.mockReturnValue(pending.promise);
        try {
            window.history.replaceState({}, '', editor + 'first/colors');
            const first = readEditor(root);
            await vi.runAllTimersAsync();
            window.history.replaceState({}, '', editor + 'second/components');
            const second = readEditor(root, { signal: consumer.signal });
            const result = active ? second : expect(second).rejects.toThrow();
            if (!active) consumer.abort();
            pending.resolve(published());
            await Promise.all([first, result]);
            expect(mocks.get).toHaveBeenCalledOnce();
            expect(getDsReadBoundary('project', 'system')?.versionId).toBe(active ? versionId : undefined);
        } finally {
            window.history.replaceState({}, '', previousLocation);
        }
    });

    it('does not replace the current boundary with a late response after navigation', async () => {
        const pending = deferred();
        mocks.get.mockReturnValue(pending.promise);
        const previousLocation = window.location.href;
        try {
            const read = readEditor(root);
            await vi.runAllTimersAsync();
            window.history.replaceState({}, '', '/projects/project/design-systems/system?version=2.0.0');
            pending.resolve(published());
            await read;
            expect(getDsReadBoundary('project', 'system')).toBeUndefined();
        } finally {
            window.history.replaceState({}, '', previousLocation);
        }
    });
});
