import type { Frame, Locator, Page } from '@playwright/test';
import { COMPARED_PROPERTIES } from './compare.ts';
import type { Capture, StyledNode } from './compare.ts';
import { clipArea, intersect } from './overlay.ts';
import type { Box } from './overlay.ts';
import type { PointState } from './types.ts';

/** Документ, в котором нарисован компонент: страница Storybook или фрейм плагина. */
export type Target = Page | Frame;

/**
 * Готовит снимок: снимает анимации, переходы и каретку, задаёт ближайшему участвующему в раскладке предку корня
 * одинаковую ширину без отступов и центрирования, выравнивает фон. Возвращает исходный фон документа.
 */
export async function prepare(
    target: Target,
    scope: string,
    root: string,
    width: string,
    background?: string,
): Promise<string> {
    return target.evaluate(
        ({ scope, root, width, background }) => {
            const doc = document;
            let style = doc.getElementById('parity-style');
            if (!style) {
                style = doc.createElement('style');
                style.id = 'parity-style';
                doc.head.append(style);
            }
            style.textContent =
                '*, *::before, *::after { transition: none !important; animation: none !important; ' +
                'caret-color: transparent !important; }';
            // Щелчок в состоянии active не должен уводить документ по ссылке компонента (Link, Breadcrumbs).
            const win = window as unknown as { __parityNoNavigation?: boolean };
            if (!win.__parityNoNavigation) {
                win.__parityNoNavigation = true;
                doc.addEventListener('click', (event) => {
                    if ((event.target as Element | null)?.closest?.('a[href]')) event.preventDefault();
                }, true);
            }
            const element = doc.querySelector(scope)?.querySelector(root);
            if (!element) throw new Error(`Корень «${root}» не найден в «${scope}»`);
            let container = element.parentElement;
            while (container && getComputedStyle(container).display === 'contents') container = container.parentElement;
            const surface = doc.querySelector<HTMLElement>('[data-preview-surface]');
            const original =
                getComputedStyle(surface ?? doc.documentElement).backgroundColor ||
                getComputedStyle(doc.body).backgroundColor;
            if (container) {
                Object.assign(container.style, {
                    display: 'block',
                    width,
                    minWidth: width,
                    maxWidth: width,
                    // Одинаковое поле вокруг компонента: запас снимка (4px) не выходит за фрейм плагина на холст редактора.
                    boxSizing: 'content-box',
                    padding: '8px',
                    margin: '0',
                    flex: 'none',
                });
            }
            if (background) {
                for (const node of [doc.documentElement, doc.body, surface]) {
                    if (node) node.style.setProperty('background', background, 'important');
                }
            }
            return original;
        },
        { scope, root, width, background },
    );
}

/** Фон документа Storybook текущей темы (`--surface-solid-primary` на `html`). */
export async function documentBackground(target: Target): Promise<string> {
    return target.evaluate(() => {
        // Снимаем подмену фона прошлой темы, иначе читается собственное значение инструмента.
        for (const node of [document.documentElement, document.body]) node.style.removeProperty('background');
        const html = getComputedStyle(document.documentElement).backgroundColor;
        return html && html !== 'rgba(0, 0, 0, 0)' ? html : getComputedStyle(document.body).backgroundColor;
    });
}

/** Нормализованные значения CSS-переменных на корне: имена — из объявлений с нужным префиксом. */
async function readVariables(target: Target, scope: string, root: string, prefixes: readonly string[]) {
    return target.evaluate(
        ({ scope, root, prefixes }) => {
            const element = document.querySelector(scope)?.querySelector(root);
            if (!(element instanceof HTMLElement)) return {};
            const names = new Set<string>();
            const take = (text: string) => {
                for (const match of text.matchAll(/(--[\w-]+)\s*:/g)) {
                    const name = match[1];
                    if (name && prefixes.some((prefix) => name.startsWith(prefix))) names.add(name);
                }
            };
            for (const sheet of document.styleSheets) {
                try {
                    for (const rule of sheet.cssRules) take(rule.cssText);
                } catch {
                    // Чужие таблицы стилей недоступны для чтения.
                }
            }
            for (let node: Element | null = element; node; node = node.parentElement) {
                take((node as HTMLElement).style?.cssText ?? '');
            }
            const probe = document.createElement('div');
            probe.style.position = 'absolute';
            probe.style.visibility = 'hidden';
            element.append(probe);
            const normalize = (value: string) => {
                if (!value) return '';
                probe.removeAttribute('style');
                probe.style.position = 'absolute';
                probe.style.visibility = 'hidden';
                if (CSS.supports('color', value)) {
                    probe.style.color = value;
                    return getComputedStyle(probe).color;
                }
                if (CSS.supports('width', value)) {
                    probe.style.width = value;
                    return getComputedStyle(probe).width;
                }
                if (CSS.supports('margin', value)) {
                    probe.style.margin = value;
                    return getComputedStyle(probe).margin;
                }
                if (CSS.supports('box-shadow', value)) {
                    probe.style.boxShadow = value;
                    return getComputedStyle(probe).boxShadow;
                }
                return value.replace(/\s+/g, ' ');
            };
            const computed = getComputedStyle(element);
            const values: Record<string, string> = {};
            for (const name of [...names].sort()) {
                const value = normalize(computed.getPropertyValue(name).trim());
                if (value) values[name] = value;
            }
            probe.remove();
            return values;
        },
        { scope, root, prefixes: [...prefixes] },
    );
}

/** Вычисленные стили корня и потомков; узлы `svg` берутся без внутренностей. */
async function readNodes(target: Target, scope: string, root: string): Promise<StyledNode[]> {
    return target.evaluate(
        ({ scope, root, properties }) => {
            const element = document.querySelector(scope)?.querySelector(root);
            if (!element) return [];
            const out: { path: string; styles: Record<string, string> }[] = [];
            const walk = (node: Element, path: string, depth: number) => {
                if (out.length >= 300 || depth > 10) return;
                const computed = getComputedStyle(node);
                const styles: Record<string, string> = {};
                for (const property of properties) styles[property] = computed.getPropertyValue(property);
                out.push({ path, styles });
                if (node.tagName.toLowerCase() === 'svg') return;
                const counters = new Map<string, number>();
                for (const child of node.children) {
                    if (child.tagName.toLowerCase() === 'style' || child.id === 'parity-style') continue;
                    const role = child.getAttribute('role');
                    const tag = child.tagName.toLowerCase() + (role ? `[${role}]` : '');
                    const index = counters.get(tag) ?? 0;
                    counters.set(tag, index + 1);
                    walk(child, `${path}>${tag}:${index}`, depth + 1);
                }
            };
            walk(element, element.tagName.toLowerCase(), 0);
            return out;
        },
        { scope, root, properties: [...COMPARED_PROPERTIES] },
    );
}

/**
 * Снимает точку: область корня с отступом 4px на странице, переменные ядра, стили и, по запросу, ARIA-снимок.
 * С `visible` снимок ограничен этой областью страницы (видимая часть фрейма плагина), а выход корня за неё
 * возвращается флагом `cropped`.
 */
export async function capture(
    page: Page,
    target: Target,
    rootLocator: Locator,
    scope: string,
    root: string,
    prefixes: readonly string[],
    withAria = false,
    visible?: Box,
): Promise<Capture & { cropped: boolean }> {
    const box = await rootLocator.boundingBox();
    if (!box) throw new Error('Корень компонента не отрисован');
    let clip: Box;
    let cropped = false;
    if (visible) {
        const area = clipArea(box, visible);
        if (!area) throw new Error('Корень вне видимой области');
        ({ clip, cropped } = area);
    } else {
        const viewport = page.viewportSize();
        const x = Math.max(0, Math.floor(box.x) - 4);
        const y = Math.max(0, Math.floor(box.y) - 4);
        clip = {
            x,
            y,
            width: Math.min(Math.ceil(box.width) + 8, (viewport?.width ?? 4000) - x),
            height: Math.min(Math.ceil(box.height) + 8, (viewport?.height ?? 4000) - y),
        };
    }
    const png = await page.screenshot({ clip, animations: 'disabled', caret: 'hide' });
    const [variables, nodes, aria] = await Promise.all([
        readVariables(target, scope, root, prefixes),
        readNodes(target, scope, root),
        withAria ? rootLocator.ariaSnapshot() : Promise.resolve(undefined),
    ]);
    return { png, variables, nodes, cropped, ...(aria !== undefined ? { aria } : {}) };
}

/** Видимая область страницы: окно, а для фрейма — пересечение его элемента с окном. */
export async function visibleArea(page: Page, frameElement?: Locator): Promise<Box> {
    const viewport = page.viewportSize() ?? { width: 4000, height: 4000 };
    const view = { x: 0, y: 0, width: viewport.width, height: viewport.height };
    if (!frameElement) return view;
    const box = await frameElement.boundingBox();
    const area = box ? intersect(box, view) : undefined;
    if (!area) throw new Error('Фрейм плагина вне окна');
    return area;
}

/** Фокусируемый элемент внутри корня (или сам корень). */
const focusable = (root: Locator) =>
    root
        .locator('xpath=self::*[@tabindex or self::button or self::input or self::a]')
        .or(root.locator('button, input, a[href], [tabindex]:not([tabindex="-1"])'))
        .first();

/** Включает состояние одинаковым действием; клавиши идут только в элемент внутри корня. */
export async function enterState(page: Page, root: Locator, state: PointState): Promise<void> {
    // Наведение без проверки, что указатель получает именно корень: у разделителей и индикаторов сверху соседи.
    if (state === 'hover') {
        await root.hover({ force: true });
    } else if (state === 'focus') {
        // Клавиша в самом элементе включает клавиатурный режим фокуса (:focus-visible).
        const target = focusable(root);
        if (!(await target.count())) throw new Error('В корне нет фокусируемого элемента');
        await target.press('Shift');
    } else {
        await root.hover({ force: true });
        await page.mouse.down();
    }
}

/** Снимает состояние: отпускает кнопку мыши, уводит указатель, снимает фокус. */
export async function leaveState(page: Page, target: Target, state: PointState): Promise<void> {
    if (state === 'active') await page.mouse.up();
    await page.mouse.move(1, 1);
    await target.evaluate(() => (document.activeElement as HTMLElement | null)?.blur());
}

/** Переменные темы (не ядра компонента) на корне — для блока темы. */
export async function readThemeVariables(target: Target, scope: string, root: string, names: readonly string[]) {
    return target.evaluate(
        ({ scope, root, names }) => {
            const element = document.querySelector(scope)?.querySelector(root);
            if (!element) return {};
            const probe = document.createElement('div');
            element.append(probe);
            const computed = getComputedStyle(element);
            const values: Record<string, string> = {};
            for (const name of names) {
                const raw = computed.getPropertyValue(name).trim();
                if (!raw) continue;
                probe.style.color = '';
                if (CSS.supports('color', raw)) {
                    probe.style.color = raw;
                    values[name] = getComputedStyle(probe).color;
                } else {
                    values[name] = raw;
                }
            }
            probe.remove();
            return values;
        },
        { scope, root, names: [...names] },
    );
}

/** Селектор корня, найденного по переменным ядра (`markRoot`). */
export const MARKED_ROOT = '[data-parity-root]';

/**
 * Помечает корень компонента без явного селектора: внешний элемент области, на котором объявлена CSS-переменная
 * ядра с префиксом компонента (значение отличается от родителя). Если переменные объявлены выше области (плагин
 * задаёт их документу), корень — первый элемент области с этими переменными. Возвращает `false`, если переменных нет.
 */
export async function markRoot(target: Target, scope: string, prefix: string): Promise<boolean> {
    return target.evaluate(
        ({ scope, prefix }) => {
            const container = document.querySelector(scope);
            if (!container) return false;
            for (const node of container.querySelectorAll('[data-parity-root]')) node.removeAttribute('data-parity-root');
            const own = (element: Element) =>
                [...getComputedStyle(element)].filter((name) => name.startsWith(prefix));
            const elements = [...container.querySelectorAll('*')];
            const declared = elements.find((element) => {
                const names = own(element);
                if (!names.length) return false;
                const parent = element.parentElement ? getComputedStyle(element.parentElement) : undefined;
                const computed = getComputedStyle(element);
                return names.some((name) => parent?.getPropertyValue(name) !== computed.getPropertyValue(name));
            });
            const found = declared ?? elements.find((element) => own(element).length > 0);
            found?.setAttribute('data-parity-root', '');
            return Boolean(found);
        },
        { scope, prefix },
    );
}

/** Селектор корня слоя, найденного `markOverlay`. */
export const MARKED_OVERLAY = '[data-parity-overlay]';

/** Область поиска корня слоя — весь документ стороны (слой может быть в портале вне области истории). */
export const DOCUMENT_SCOPE = ':root';

/**
 * Помечает корень слоя: первый элемент документа по селектору слоя с ненулевыми размерами. Отдельный атрибут, чтобы
 * не сбросить метку корня поля (`data-parity-root`). Возвращает `false`, если слой не открыт.
 */
export async function markOverlay(target: Target, selector: string): Promise<boolean> {
    return target.evaluate((selector) => {
        for (const node of document.querySelectorAll('[data-parity-overlay]')) node.removeAttribute('data-parity-overlay');
        const found = [...document.querySelectorAll(selector)].find((element) => {
            const rect = element.getBoundingClientRect();
            return rect.width > 0 && rect.height > 0;
        });
        found?.setAttribute('data-parity-overlay', '');
        return Boolean(found);
    }, selector);
}
