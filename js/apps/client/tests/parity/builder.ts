import type { BrowserContext, Frame, FrameLocator, Locator, Page } from '@playwright/test';
import { getAuthStorageKeys } from '../../src/api/authStorageKeys.ts';
import type { ParityOptions } from './options.ts';
import type { ApiMetaParam } from './compare.ts';
import type { ArgValue, BuilderArg, BuilderComponentModel, MatrixPoint, PairMapping } from './types.ts';

/** Контейнер компонента во фрейме web-плагина. */
export const PLUGIN_SCOPE = '[data-preview]';

/** Фрейм web-плагина на странице клиента. */
const PLUGIN_FRAME = 'iframe[src*="/web-preview/"]';

/** Дизайн-система билдера, найденная по имени. */
export type DesignSystemContext = Readonly<{ projectId: string; designSystemId: string; tenantId: string; name: string }>;

/** Голова журнала изменений дизайн-системы. */
export type JournalHead = Readonly<{ total: string | null; first: string | null }>;

/** Результат отрисовки плагином (`sdds.preview.result`). */
export type PluginResult = Readonly<{ type?: string; code?: string; message?: string }>;

/** Сведения о плагине из его манифеста и меты. */
export type PluginInfo = Readonly<{ coreVersion: string; build: string; params: Readonly<Record<string, ApiMetaParam[]>> }>;

/** Вход через форму `/login`. */
export async function login(page: Page, options: ParityOptions): Promise<void> {
    await page.goto(new URL('login', options.clientUrl).href, { waitUntil: 'domcontentloaded' });
    await page.getByPlaceholder('Введите логин').fill(options.username);
    await page.getByPlaceholder('Введите пароль').fill(options.password);
    await page.getByPlaceholder('Введите пароль').press('Enter');
    await page.waitForURL((url) => !url.pathname.endsWith('/login'), { timeout: 30_000 });
}

/** Токен доступа клиента из `localStorage`. */
export async function accessToken(page: Page): Promise<string> {
    const keys = getAuthStorageKeys(new URL(page.url()));
    const token = await page.evaluate((key) => localStorage.getItem(key), keys.accessToken);
    if (!token) throw new Error('Клиент не сохранил токен доступа после входа');
    return token;
}

async function getJson<T>(gatewayUrl: string, path: string, token: string): Promise<{ data: T; headers: Headers }> {
    const response = await fetch(new URL(path.replace(/^\//, ''), gatewayUrl), {
        headers: { Authorization: `Bearer ${token}` },
        signal: AbortSignal.timeout(20_000),
    });
    if (!response.ok) throw new Error(`GET ${path}: HTTP ${response.status}`);
    return { data: (await response.json()) as T, headers: response.headers };
}

/** Находит дизайн-систему по имени; при неоднозначности требует проект. */
export async function resolveDesignSystem(options: ParityOptions, token: string): Promise<DesignSystemContext> {
    type Project = { id: string };
    type DesignSystem = { id: string; name: string; projectId: string; themePreviews?: { tenantId: string }[] };
    const projects = options.projectId
        ? [{ id: options.projectId }]
        : (await getJson<Project[]>(options.gatewayUrl, '/api/projects', token)).data;
    const found: DesignSystem[] = [];
    for (const project of projects) {
        const { data } = await getJson<DesignSystem[]>(options.gatewayUrl, `/api/projects/${project.id}/design-systems`, token);
        found.push(...data.filter((ds) => ds.name === options.designSystem));
    }
    if (!found.length) throw new Error(`Дизайн-система «${options.designSystem}» не найдена`);
    if (found.length > 1) {
        throw new Error(`Дизайн-систем «${options.designSystem}» несколько: укажите проект (--project)`);
    }
    const ds = found[0] as DesignSystem;
    const tenantId = ds.themePreviews?.[0]?.tenantId;
    if (!tenantId) throw new Error(`У дизайн-системы «${ds.name}» нет темы`);
    return { projectId: ds.projectId, designSystemId: ds.id, tenantId, name: ds.name };
}

/** Число записей и последняя запись журнала изменений дизайн-системы. */
export async function journalHead(options: ParityOptions, token: string, ds: DesignSystemContext): Promise<JournalHead> {
    const { data, headers } = await getJson<{ changeId?: string }[]>(
        options.gatewayUrl,
        `/api/projects/${ds.projectId}/design-systems/${ds.designSystemId}/changes`,
        token,
    );
    return { total: headers.get('x-ds-journal-total'), first: data[0]?.changeId ?? null };
}

/**
 * Скрипт во всех фреймах до загрузки: фрейм плагина запоминает `requestId` полученных payload, страница клиента —
 * результаты плагина.
 */
export async function installPreviewListeners(context: BrowserContext): Promise<void> {
    await context.addInitScript(() => {
        type Store = { payloads: string[]; results: { requestId: string; result: unknown }[] };
        const store: Store = { payloads: [], results: [] };
        (window as unknown as { __parity: Store }).__parity = store;
        window.addEventListener('message', (event: MessageEvent) => {
            const data = event.data as { type?: string; requestId?: string; payload?: { requestId?: string }; result?: unknown };
            if (data?.type === 'sdds.preview.payload') {
                const id = data.payload?.requestId ?? data.requestId;
                if (id) store.payloads.push(id);
            } else if (data?.type === 'sdds.preview.result' && data.requestId) {
                store.results.push({ requestId: data.requestId, result: data.result });
            }
        });
    });
}

const SELECTED_DEFAULT = /^По умолчанию \((.+)\)$/;

/** Редактор компонента дизайн-системы и превью web-плагина. */
export class BuilderEditor {
    readonly page: Page;
    private readonly options: ParityOptions;
    private readonly ds: DesignSystemContext;
    private lastResult: PluginResult = {};
    private current: { configuration?: string; variations: Record<string, string>; args: Record<string, ArgValue> } = {
        variations: {},
        args: {},
    };

    constructor(page: Page, options: ParityOptions, ds: DesignSystemContext) {
        this.page = page;
        this.options = options;
        this.ds = ds;
    }

    private get inspector(): Locator {
        return this.page.getByRole('complementary', { name: 'Вариации и свойства' });
    }

    private get argsPanel(): Locator {
        return this.page.locator('[aria-label="Аргументы story"]');
    }

    get frameLocator(): FrameLocator {
        return this.page.frameLocator(PLUGIN_FRAME);
    }

    /** Элемент фрейма плагина на странице клиента: его видимая часть ограничивает снимок слоя. */
    get frameElement(): Locator {
        return this.page.locator(PLUGIN_FRAME).first();
    }

    frame(): Frame {
        const frame = this.page.frames().find((candidate) => candidate.url().includes('/web-preview/'));
        if (!frame) throw new Error('Фрейм web-плагина превью не найден');
        return frame;
    }

    root(selector: string): Locator {
        return this.frameLocator.locator(PLUGIN_SCOPE).locator(selector).first();
    }

    /** Открывает редактор компонента и ждёт первую отрисовку плагина. */
    async open(component: string): Promise<void> {
        const { projectId, designSystemId, tenantId } = this.ds;
        const path = `projects/${projectId}/design-systems/${designSystemId}/themes/${tenantId}/components/${component}`;
        await this.page.goto(new URL(path, this.options.clientUrl).href, { waitUntil: 'domcontentloaded' });
        await this.inspector.getByRole('region', { name: 'Вариации' }).waitFor({ timeout: 60_000 });
        await this.page.waitForFunction(() =>
            [...document.querySelectorAll('iframe')].some((frame) => frame.src.includes('/web-preview/')),
        );
        // Билдер может не отправить компонент в плагин (например, нет зависимостей в дизайн-системе): тогда вместо
        // превью — сообщение, и ждать отрисовку бессмысленно.
        const outcome = await this.page.waitForFunction(
            () => {
                if (((window as unknown as { __parity?: { results: unknown[] } }).__parity?.results.length ?? 0) > 0) return { ok: true };
                const message = [...document.querySelectorAll('body *')]
                    .filter((element) => element.textContent?.trim().startsWith('Превью недоступно'))
                    .pop()
                    ?.textContent?.trim();
                return message ? { ok: false, message } : false;
            },
            undefined,
            { timeout: 60_000 },
        );
        const result = (await outcome.jsonValue()) as { ok: boolean; message?: string };
        if (!result.ok) throw new Error(result.message);
        this.lastResult = await this.latestResult();
        this.current = { variations: {}, args: {} };
    }

    /** Модель компонента из инспектора: конфигурации, вариации со стилями, аргументы story, истории. */
    async model(): Promise<BuilderComponentModel> {
        const configuration = this.page.getByRole('combobox', { name: 'Конфигурация' });
        const configurations = (await configuration.count()) ? await optionTexts(configuration) : ['default'];
        const variations: Record<string, string[]> = {};
        const defaults: Record<string, string> = {};
        const region = this.inspector.getByRole('region', { name: 'Вариации' });
        for (const combobox of await region.getByRole('combobox').all()) {
            const label = await combobox.evaluate(
                (element) =>
                    element.getAttribute('aria-label') ??
                    (element as HTMLSelectElement).labels?.[0]?.textContent?.trim() ??
                    '',
            );
            const options = await optionTexts(combobox);
            const fallback = options.map((text) => SELECTED_DEFAULT.exec(text)?.[1]).find(Boolean);
            const styles = options.filter((text) => !SELECTED_DEFAULT.test(text));
            const start = fallback && styles.includes(fallback) ? fallback : styles[0];
            if (!label || !start) continue;
            variations[label] = [start, ...styles.filter((style) => style !== start)];
            defaults[label] = start;
        }
        const args = await this.readArgs();
        const storyChoice = this.storyChoice();
        const stories = (await storyChoice.count()) ? await this.storyItems() : [];
        return {
            configurations,
            variations,
            variationLabels: Object.fromEntries(Object.keys(variations).map((name) => [name, name])),
            defaults,
            args,
            stories,
        };
    }

    private async readArgs(): Promise<BuilderArg[]> {
        if (!(await this.argsPanel.count())) return [];
        return this.argsPanel.evaluate((panel) => {
            const rows: { name: string; label: string; kind: 'boolean' | 'enum' | 'text'; options?: string[]; value: string | boolean }[] = [];
            for (const row of panel.querySelectorAll('label[title]')) {
                const name = row.getAttribute('title') ?? '';
                const switchInput = row.querySelector('input[role="switch"]') as HTMLInputElement | null;
                const select = row.querySelector('select');
                const input = row.querySelector('input:not([role="switch"])') as HTMLInputElement | null;
                const label = (switchInput ?? select ?? input)?.getAttribute('aria-label') ?? name;
                if (switchInput) rows.push({ name, label, kind: 'boolean', value: switchInput.checked });
                else if (select) {
                    const options = [...select.options].map((option) => option.value);
                    rows.push({ name, label, kind: 'enum', options, value: select.value });
                } else if (input) rows.push({ name, label, kind: 'text', value: input.value });
            }
            return rows;
        });
    }

    /** Выбор story плагина — первая строка секции «Предпросмотр» инспектора, вне списка аргументов. */
    private storyChoice(): Locator {
        return this.inspector.getByRole('combobox', { name: 'История', exact: true });
    }

    private async storyItems(): Promise<string[]> {
        const items = await this.storyChoice().locator('option').allTextContents();
        return items.map((text) => text.trim()).filter(Boolean);
    }

    /** Выбирает story плагина (выбор «История» есть только при нескольких story). */
    async selectStory(name: string): Promise<void> {
        const choice = this.storyChoice();
        if (!(await choice.count())) return;
        const selected = await choice.evaluate((select: HTMLSelectElement) => select.selectedOptions[0]?.textContent ?? '');
        if (selected.trim() === name) return;
        await this.change(() => choice.selectOption({ label: name }));
        this.current = { variations: {}, args: {} };
    }

    /** Переключает тему превью кнопкой «Тёмная тема». */
    async setTheme(theme: 'light' | 'dark'): Promise<void> {
        const toggle = this.page.getByRole('switch', { name: 'Тёмная тема' });
        const dark = (await toggle.getAttribute('aria-checked')) === 'true';
        if (dark === (theme === 'dark')) return;
        await this.change(() => toggle.click());
    }

    /** Применяет точку: конфигурацию, стили вариаций и аргументы story; возвращает результат плагина. */
    async applyPoint(point: MatrixPoint, mapping: PairMapping): Promise<PluginResult> {
        const configuration = this.page.getByRole('combobox', { name: 'Конфигурация' });
        if ((await configuration.count()) && this.current.configuration !== point.appearance) {
            await this.change(() => configuration.selectOption({ label: point.appearance }));
            this.current.configuration = point.appearance;
        }
        const region = this.inspector.getByRole('region', { name: 'Вариации' });
        for (const [variation, style] of Object.entries(point.variations)) {
            if (!style || this.current.variations[variation] === style) continue;
            await this.change(() => region.getByRole('combobox', { name: variation, exact: true }).selectOption({ label: style }));
            this.current.variations[variation] = style;
        }
        for (const [name, arg] of Object.entries(mapping.builderArgs)) {
            const value = point.args[name] ?? mapping.baseArgs[name];
            if (value === undefined || this.current.args[name] === value) continue;
            const row = this.argsPanel.locator(`label[title="${arg.name}"]`);
            if (arg.kind === 'boolean') {
                const input = row.locator('input[role="switch"]');
                if ((await input.isChecked()) !== Boolean(value)) await this.change(() => input.click());
            } else if (arg.kind === 'enum') {
                const select = row.locator('select');
                if ((await select.inputValue()) !== String(value)) {
                    const values = await select.locator('option').evaluateAll((options) => options.map((option) => (option as HTMLOptionElement).value));
                    if (!values.includes(String(value))) {
                        throw new Error(`Значения «${String(value)}» аргумента «${arg.label}» нет в story плагина (${values.join(', ')})`);
                    }
                    await this.change(() => select.selectOption(String(value)));
                }
            } else {
                const input = row.locator('input');
                if ((await input.inputValue()) !== String(value)) await this.change(() => input.fill(String(value)));
            }
            this.current.args[name] = value;
        }
        return this.lastResult;
    }

    /**
     * Выполняет изменение и ждёт отрисовку: если плагин за таймаут получил новый payload — его результат с тем же
     * `requestId`, иначе payload не изменился (клиент не шлёт неизменённый) и отрисовка прежняя.
     */
    private async change(action: () => Promise<unknown>): Promise<void> {
        const frame = this.frame();
        const before = await frame.evaluate(() => (window as unknown as { __parity: { payloads: string[] } }).__parity.payloads.length);
        await action();
        let requestId: string | undefined;
        const deadline = Date.now() + 2500;
        while (Date.now() < deadline) {
            requestId = await frame.evaluate(
                (count) => {
                    const { payloads } = (window as unknown as { __parity: { payloads: string[] } }).__parity;
                    return payloads.length > count ? payloads[payloads.length - 1] : undefined;
                },
                before,
            );
            if (requestId) break;
            await this.page.waitForTimeout(100);
        }
        if (!requestId) return;
        const handle = await this.page.waitForFunction(
            (id) => {
                const store = (window as unknown as { __parity: { payloads: string[]; results: { requestId: string; result: unknown }[] } }).__parity;
                return store.results.find((entry) => entry.requestId === id)?.result ?? false;
            },
            requestId,
            { timeout: 60_000 },
        );
        this.lastResult = (await handle.jsonValue()) as PluginResult;
        await frame.evaluate(
            () =>
                new Promise<void>((resolve) => {
                    void document.fonts.ready.then(() => requestAnimationFrame(() => requestAnimationFrame(() => resolve())));
                }),
        );
    }

    /**
     * Перезагружает фрейм плагина и ждёт отрисовку: плагин заново монтирует story с текущими аргументами клиента.
     * Нужен для пропсов, которые ядро читает только при монтировании (`alwaysOpened` у Combobox), — как адрес
     * истории Storybook с закреплёнными аргументами.
     */
    async remount(): Promise<void> {
        const before = await this.page.evaluate(() => (window as unknown as { __parity: { results: unknown[] } }).__parity.results.length);
        // Перезагрузка уничтожает контекст выполнения фрейма до ответа evaluate.
        await this.frame()
            .evaluate(() => location.reload())
            .catch(() => undefined);
        const handle = await this.page.waitForFunction(
            (count) => {
                const { results } = (window as unknown as { __parity: { results: { result: unknown }[] } }).__parity;
                return results.length > count ? (results[results.length - 1]?.result ?? false) : false;
            },
            before,
            { timeout: 60_000 },
        );
        this.lastResult = (await handle.jsonValue()) as PluginResult;
        await this.page.waitForTimeout(300);
        await this.frame().evaluate(
            () =>
                new Promise<void>((resolve) => {
                    void document.fonts.ready.then(() => requestAnimationFrame(() => requestAnimationFrame(() => resolve())));
                }),
        );
    }

    private async latestResult(): Promise<PluginResult> {
        return this.page.evaluate(() => {
            const { results } = (window as unknown as { __parity: { results: { result: unknown }[] } }).__parity;
            return (results[results.length - 1]?.result ?? {}) as { type?: string };
        });
    }

    /** Ошибка отрисовки плагина последнего изменения. */
    renderError(): string | undefined {
        const result = this.lastResult;
        if (!result.type || result.type === 'success') return undefined;
        return [result.code, result.message].filter(Boolean).join(': ') || result.type;
    }

    /** Имена переменных темы, которые плагин объявил на поверхности (всё, кроме переменных ядра). */
    async themeVariableNames(): Promise<string[]> {
        return this.frame().evaluate(() => {
            const surface = document.querySelector<HTMLElement>('[data-preview-surface]');
            return surface ? [...surface.style].filter((name) => name.startsWith('--') && !name.startsWith('--plasma-')) : [];
        });
    }

    /** Манифест и мета плагина по адресу фрейма. */
    async pluginInfo(): Promise<PluginInfo> {
        const base = new URL('.', this.frame().url());
        const manifest = (await (await fetch(new URL('preview-plugin.json', base))).json()) as {
            plasmaNewHopeVersion?: string;
            version?: string;
        };
        const meta = (await (await fetch(new URL('api-meta.json', base))).json()) as {
            componentName: string;
            params: ApiMetaParam[];
        }[];
        return {
            coreVersion: manifest.plasmaNewHopeVersion ?? 'неизвестна',
            build: manifest.version ?? 'неизвестна',
            params: Object.fromEntries(meta.map((entry) => [entry.componentName, entry.params])),
        };
    }
}

async function optionTexts(select: Locator): Promise<string[]> {
    return select.evaluate((element) =>
        element instanceof HTMLSelectElement ? [...element.options].map((option) => option.text.trim()) : [],
    );
}
