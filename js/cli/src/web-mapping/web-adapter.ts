import bundledAdapter from '../data/web-adapter.json' with { type: 'json' };

/** Шаблоны одной конфигурации: свойство → ключ ядра → шаблон (`0 $1`). */
export type StyleTemplates = Record<string, Record<string, string>>;

/** Шаблоны по значению вариации: вариация ядра (`size`) → значение (`xl`) → шаблоны в формате `templates`. */
export type VariationTemplates = Record<string, Record<string, StyleTemplates>>;

/** Шаблоны одной пары «свойство + ключ ядра» по значению вариации: вариация → значение → шаблон. */
export type TemplatesByVariation = Record<string, Record<string, string>>;

/** Конфигурация записи `web-adapter.json`: базовые шаблоны и шаблоны по значению вариации. */
export interface WebAdapterStyle {
    templates?: StyleTemplates;
    variationTemplates?: VariationTemplates;
}

/** Запись `web-adapter.json`: компонент по имени в написании `meta.json`, пустые поля опущены. */
export interface WebAdapterEntry {
    componentName: string;
    name: string;
    description?: string;
    compose?: string[];
    styles?: Record<string, WebAdapterStyle>;
}

export type WebAdapter = WebAdapterEntry[];

/** Встроенный `src/data/web-adapter.json`: имена, описания, шаблоны web-параметров и compose-связи компонентов. */
export const webAdapter: WebAdapter = bundledAdapter as WebAdapter;

/** Подстановка `$1…$n`; номер без значения остаётся как есть (`$2` при одном значении). */
export const applyTemplate = (template: string, values: readonly string[]): string =>
    template.replace(/\$(\d+)/g, (placeholder, index: string) => values[Number(index) - 1] ?? placeholder);

/** Базовый шаблон пары «свойство + ключ ядра» и её шаблоны по значению вариации из конфигурации записи. */
export const pairTemplates = (
    style: WebAdapterStyle | undefined,
    property: string,
    param: string,
): { base?: string; byVariation?: TemplatesByVariation } => {
    const base = style?.templates?.[property]?.[param] || undefined;
    let byVariation: TemplatesByVariation | undefined;
    for (const [variation, values] of Object.entries(style?.variationTemplates ?? {})) {
        for (const [value, templates] of Object.entries(values)) {
            const template = templates[property]?.[param];
            if (!template) continue;
            byVariation ??= {};
            (byVariation[variation] ??= {})[value] = template;
        }
    }
    return byVariation ? { base, byVariation } : { base };
};

/** Имя записи `styles` адаптера, с которой начинается выбор без имени конфигурации. */
export const DEFAULT_CONFIGURATION = 'default';

/**
 * Шаблоны пары «свойство + ключ ядра» для конфигурации компонента: запись этой конфигурации в `styles`, если в ней
 * есть базовый шаблон пары; иначе запись `default`; у компонента без записи `default` (Tabs, TabItem, IconTabItem) —
 * первая по порядку файла запись с базовым шаблоном пары. Пара, шаблон которой есть только у другой конфигурации
 * (`clear`), конфигурации `default` шаблона не даёт. Без имени конфигурации выбор начинается с
 * `default`. Шаблоны по значению вариации берутся из той же записи, что базовый. Правило общее для генератора и
 * web-плагина превью.
 */
export const configurationPairTemplates = (
    styles: Readonly<Record<string, WebAdapterStyle | undefined>> | undefined,
    configuration: string | undefined,
    property: string,
    param: string,
): { base?: string; byVariation?: TemplatesByVariation } => {
    const preferred = [configuration, DEFAULT_CONFIGURATION].filter((name): name is string => Boolean(name));
    for (const name of preferred) {
        const pair = pairTemplates(styles?.[name], property, param);
        if (pair.base) return pair;
    }
    if (styles?.[DEFAULT_CONFIGURATION]) return {};
    for (const style of Object.values(styles ?? {})) {
        const pair = pairTemplates(style, property, param);
        if (pair.base) return pair;
    }
    return {};
};

/**
 * Шаблон пары для выбранных значений вариаций (вариация → значение): шаблон значения вариации, если он есть,
 * иначе базовый, иначе `undefined`. Шаблоны пары задаются не больше чем в одной вариации, поэтому порядок обхода
 * выбранных значений результата не меняет.
 */
export const selectTemplate = (
    base: string | undefined,
    byVariation: TemplatesByVariation | undefined,
    selection: Readonly<Record<string, string>>,
): string | undefined => {
    if (byVariation) {
        for (const [variation, value] of Object.entries(selection)) {
            const template = byVariation[variation]?.[value];
            if (template) return template;
        }
    }
    return base || undefined;
};

/** Имя из `meta.json` в имя компонента кода: `icon-tab-item` → `IconTabItem`. */
export const toComponentName = (kebab: string): string =>
    kebab
        .split(/[.-]/)
        .map((segment) => segment.charAt(0).toUpperCase() + segment.slice(1))
        .join('');

/**
 * Дочерние компоненты `compose` записи в порядке файла: `id` — имя в написании `meta.json`, `name` — имя кода
 * из записи адаптера, а без неё — `toComponentName`.
 */
export const composeOf = (entry: WebAdapterEntry | undefined, adapter: WebAdapter): Array<{ id: string; name: string }> =>
    (entry?.compose ?? []).map((id) => ({
        id,
        name: adapter.find((item) => item.componentName === id)?.name ?? toComponentName(id),
    }));
