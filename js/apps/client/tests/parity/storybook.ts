import type { Locator, Page } from '@playwright/test';
import type { ArgCondition, PointArgs, StoryArgType, StoryMeta } from './types.ts';

/** Контейнер историй в iframe Storybook. */
export const STORYBOOK_SCOPE = '#storybook-root';

/** Истории из `index.json`: id → заголовок. Недоступный Storybook — ошибка с адресом. */
export async function loadStoryIndex(storybookUrl: string): Promise<Map<string, string>> {
    const url = new URL('index.json', storybookUrl).href;
    let response: Response;
    try {
        response = await fetch(url, { signal: AbortSignal.timeout(10_000) });
    } catch {
        throw new Error(`Storybook не ответил: ${url}`);
    }
    if (!response.ok) throw new Error(`Storybook не отдал index.json: ${url} (HTTP ${response.status})`);
    const index = (await response.json()) as { entries?: Record<string, { type?: string; title?: string }> };
    const stories = new Map<string, string>();
    for (const [id, entry] of Object.entries(index.entries ?? {})) {
        if (entry.type === 'story') stories.set(id, entry.title ?? id);
    }
    return stories;
}

type RawArgType = {
    name?: string;
    options?: unknown[];
    control?: { type?: string } | string | false;
    type?: { name?: string; value?: unknown };
    if?: ArgCondition;
    table?: { disable?: boolean };
};

/** Перевод `argTypes` Storybook во внутреннее описание аргументов. */
export function toArgTypes(raw: Record<string, RawArgType>): StoryArgType[] {
    return Object.entries(raw)
        .filter(([, argType]) => argType.table?.disable !== true && argType.control !== false)
        .map(([name, argType]) => {
            const control = typeof argType.control === 'object' && argType.control ? argType.control.type : argType.control;
            const typeValues = argType.type?.name === 'enum' && Array.isArray(argType.type.value) ? argType.type.value : undefined;
            const options = (argType.options ?? typeValues)?.map(String);
            const kind: StoryArgType['kind'] =
                control === 'boolean' || argType.type?.name === 'boolean'
                    ? 'boolean'
                    : options?.length
                      ? 'enum'
                      : 'other';
            return {
                name,
                kind,
                ...(options?.length ? { options } : {}),
                ...(argType.if ? { condition: argType.if } : {}),
            };
        });
}

/** История Storybook, открытая один раз; аргументы и тема меняются через канал превью. */
export class StorybookStory {
    readonly page: Page;
    private readonly baseUrl: string;
    private storyId = '';
    private initialArgs: PointArgs = {};
    private readonly touched = new Set<string>();
    private known = new Set<string>();

    constructor(page: Page, baseUrl: string) {
        this.page = page;
        this.baseUrl = baseUrl;
    }

    /**
     * Открывает историю. `mountArgs` передаются в адресе: часть пропсов (например, `alwaysOpened`) компонент
     * читает только при монтировании, и `updateStoryArgs` их не меняет.
     */
    async open(storyId: string, mountArgs: Readonly<PointArgs> = {}): Promise<StoryMeta> {
        this.storyId = storyId;
        this.touched.clear();
        // Storybook молча отбрасывает строки вне `[a-zA-Z0-9 _-]`, а строку из цифр читает числом.
        const args = Object.entries(mountArgs)
            .map(([name, value]) => {
                if (typeof value === 'string' && !/^[a-zA-Z _-][a-zA-Z0-9 _-]*$/.test(value)) {
                    throw new Error(`Закреплённый аргумент «${name}» нельзя передать в адресе истории: «${value}»`);
                }
                return `${name}:${typeof value === 'boolean' ? `!${value}` : String(value)}`;
            })
            .join(';');
        const query = `id=${encodeURIComponent(storyId)}&viewMode=story${args ? `&args=${encodeURIComponent(args)}` : ''}`;
        const url = new URL(`iframe.html?${query}`, this.baseUrl).href;
        await this.page.goto(url, { waitUntil: 'load' });
        await this.page.waitForFunction(
            (id) => {
                type Render = { id?: string; story?: unknown };
                const preview = (window as unknown as { __STORYBOOK_PREVIEW__?: { storyRenders?: Render[] } })
                    .__STORYBOOK_PREVIEW__;
                const loaded = preview?.storyRenders?.some((render) => render.id === id && render.story);
                return Boolean(loaded) && (document.querySelector('#storybook-root')?.childElementCount ?? 0) > 0;
            },
            storyId,
            { timeout: 30_000 },
        );
        const raw = await this.page.evaluate((id) => {
            type Render = { id?: string; story?: { argTypes?: unknown; initialArgs?: unknown } };
            const preview = (window as unknown as { __STORYBOOK_PREVIEW__: { storyRenders: Render[] } }).__STORYBOOK_PREVIEW__;
            const story = preview.storyRenders.find((render) => render.id === id)?.story;
            return JSON.parse(JSON.stringify({ argTypes: story?.argTypes ?? {}, initialArgs: story?.initialArgs ?? {} }));
        }, storyId);
        this.initialArgs = raw.initialArgs as PointArgs;
        this.known = new Set([...Object.keys(raw.argTypes as object), ...Object.keys(this.initialArgs)]);
        await this.settle();
        return {
            storyId,
            argTypes: toArgTypes(raw.argTypes as Record<string, RawArgType>),
            initialArgs: this.initialArgs,
        };
    }

    /** Выставляет аргументы точки (прочие ранее изменённые — к исходным) и ждёт `storyRendered`. */
    async setArgs(pointArgs: PointArgs): Promise<void> {
        // Аргументы, которых у истории нет (текст только из story билдера), в Storybook не передаются.
        const args = Object.fromEntries(Object.entries(pointArgs).filter(([name]) => this.known.has(name)));
        const updatedArgs: PointArgs = {};
        for (const name of this.touched) if (!(name in args)) updatedArgs[name] = this.initialArgs[name];
        Object.assign(updatedArgs, args);
        for (const name of Object.keys(args)) this.touched.add(name);
        await this.emit('updateStoryArgs', { storyId: this.storyId, updatedArgs });
    }

    /** Включает тему sdds-serv (`sdds-serv:light` или `sdds-serv:dark`). */
    async setTheme(theme: 'light' | 'dark'): Promise<void> {
        await this.emit('updateGlobals', { globals: { theme: `sdds-serv:${theme}` } });
    }

    /** Загружено ли начертание шрифта (статус `loaded`, а не только завершение `document.fonts.ready`). */
    async fontLoaded(family: string): Promise<boolean> {
        return this.page.evaluate(async (family) => {
            // История без текста начертание не загружает: загружается явно.
            await document.fonts.load(`16px "${family}"`).catch(() => []);
            await document.fonts.ready;
            return [...document.fonts].some((face) => face.family.replace(/["']/g, '') === family && face.status === 'loaded');
        }, family);
    }

    root(selector: string): Locator {
        return this.page.locator(STORYBOOK_SCOPE).locator(selector).first();
    }

    private async emit(event: string, payload: unknown): Promise<void> {
        await this.page.evaluate(
            ({ event, payload }) =>
                new Promise<void>((resolve) => {
                    type Channel = { once(name: string, fn: () => void): void; emit(name: string, data: unknown): void };
                    const channel = (window as unknown as { __STORYBOOK_PREVIEW__: { channel: Channel } }).__STORYBOOK_PREVIEW__
                        .channel;
                    const timer = setTimeout(resolve, 5000);
                    // Подписка до emit: storyRendered приходит раньше storyArgsUpdated.
                    channel.once('storyRendered', () => {
                        clearTimeout(timer);
                        resolve();
                    });
                    channel.emit(event, payload);
                }),
            { event, payload },
        );
        await this.settle();
    }

    private async settle(): Promise<void> {
        await this.page.evaluate(
            () =>
                new Promise<void>((resolve) => {
                    void document.fonts.ready.then(() => requestAnimationFrame(() => requestAnimationFrame(() => resolve())));
                }),
        );
    }
}
