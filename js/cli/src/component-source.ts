import { readFile } from 'node:fs/promises';
import { join } from 'node:path';

import type {
    ComponentAPI,
    Config,
    Meta,
    PropConfig,
    PropType,
    StyleConfig,
    ConfigurationAdjustment,
    WebToken,
} from './generator/componentBuilder/type.ts';
import {
    basePropertyParams,
    colorSchemeVariationName,
    composeOf,
    RUNTIME_PROP_TYPE,
    runtimeKeysOf,
    variationCoreProblem,
    describeVariationProblem,
    configurationPairTemplates,
    toComponentName,
    type ApiMetaComponent,
    type WebAdapterStyle,
    type WebAdapter,
} from './web-mapping/index.ts';

export type { ApiMetaComponent } from './web-mapping/index.ts';

/**
 * Сборка метаданных генератора из выгрузки `dsbuilder components fetch` и web-маппингов.
 *
 * Генератор ждёт прежнюю модель `Meta` (связи через идентификаторы, web-маппинг в `sources.api`),
 * а данные лежат в трёх источниках: значения — в native-конфигах `components/`, имена
 * web-параметров — в аннотациях токенов установленного пакета компонентов (собираются на каждый
 * запуск), имена, описания, шаблоны и compose-связи — в `web-adapter.json`, по умолчанию встроенном в CLI
 * (`src/data/web-adapter.json`).
 * Идентификаторы строятся из имён: генератору они нужны только для связей внутри одного компонента.
 */

interface NativeValue {
    type: string;
    value?: unknown;
    default?: unknown;
    adjustment?: unknown;
    states?: Array<{ state: string[]; value: unknown }>;
}

/** Вид вариации: перечисление, флаг или перечисление с ролью цветовой схемы (`view`). */
export interface NativeBinding {
    name: string;
    type: 'enum' | 'boolean' | 'view';
    values?: Array<string | boolean>;
    defaultValue?: string | boolean;
}

/** Ссылка на значение вариации в `binding` записи. */
export interface NativeBindingRef {
    name: string;
    value: string | boolean;
}

/**
 * Запись цветовой схемы в `view` выгрузки (`ConfigCodec.encode` frontend-kt). Ключ записи — `authoredId` значения (или
 * его имя), а не имя стиля: вариацию и стиль задаёт `binding` записи.
 */
export interface NativeViewEntry {
    props?: Record<string, NativeValue>;
    binding?: NativeBindingRef[];
}

export interface NativeVariationEntry {
    id: string;
    binding: NativeBindingRef[];
    /** Стиль без значений выгрузка отдаёт без поля. */
    props?: Record<string, NativeValue>;
    /** Пересечения со схемой: `binding` вариации + `binding` записи. */
    view?: Record<string, NativeViewEntry>;
}

export interface NativeConfig {
    props?: Record<string, NativeValue>;
    /** Значения вариации цветовой схемы без пересечений. */
    view?: Record<string, NativeViewEntry>;
    bindings?: NativeBinding[];
    variations?: NativeVariationEntry[];
}

interface PackageMeta {
    components: Array<{ componentName: string; styleName: string; config: string }>;
}

export interface ComponentSourcePaths {
    /** Каталог выгрузки: `meta.json` и конфиги. */
    componentsDirectory: string;
    /** Данные `web-adapter.json`: имена, описания, шаблоны и compose-связи компонентов. */
    webAdapter: WebAdapter;
    /** Маппинги Style API установленного пакета компонентов, собранные `buildApiMeta`. */
    apiMeta: ApiMetaComponent[];
}

const readJson = async <T>(path: string): Promise<T> => JSON.parse(await readFile(path, 'utf8')) as T;

/**
 * Типографика хранится ссылкой на токен экрана, а генератор подставляет экран сам; legacy-выгрузка
 * срезала префикс так же.
 */
const stripScreen = (value: string) => value.replace(/^screen-\w+\./, '');

/** Значение в форме генератора: строкой, как его отдавала legacy-выгрузка; значение `enum` — литерал как есть. */
const toValue = (value: unknown, type: string): string | undefined => {
    if (value === undefined || value === null) {
        return undefined;
    }
    const text = String(value);
    return type === 'typography' ? stripScreen(text) : text;
};

/** Цвет и градиент лежат в `default`, остальные типы — в `value`. */
const toPropConfig = (id: string, native: NativeValue): PropConfig => {
    const prop: PropConfig = {
        id,
        value: toValue(native.default ?? native.value, native.type),
        states: (native.states ?? []).map(({ state, value }) => ({
            state: state as never,
            value: toValue(value, native.type),
        })),
    };
    if (native.adjustment !== undefined && native.adjustment !== null) {
        prop.adjustment = String(native.adjustment);
    }
    return prop;
};

/**
 * Тип свойства для выбора класса значения в генераторе.
 *
 * Берётся из выгрузки, а не из аннотации токена: аннотация описывает CSS-значение целиком
 * (`itemPadding` — `value`, потому что это `0 8px`), а выгрузка — то, что лежит в модели
 * (`dimension`, раскладываемый шаблоном `0 $1`). Градиент — заливка слота `color`.
 */
const toPropType = (type: string): PropType => (type === 'gradient' ? 'color' : type) as PropType;

const styleId = (variation: string, style: string | boolean) => `${variation}:${String(style)}`;

/** Вариация цветовой схемы: по роли (вид `view`), без роли у всех вариаций — по имени `view`. */
const colorScheme = (bindings: NativeBinding[]): { colorSchemeVariationID?: string } => {
    const name = colorSchemeVariationName(bindings.map((item) => ({ name: item.name, colorScheme: item.type === 'view' })));
    return name ? { colorSchemeVariationID: name } : {};
};

const membersKey = (binding: NativeBindingRef[]) =>
    binding
        .map(({ name, value }) => `${name}=${String(value)}`)
        .sort()
        .join('|');

/**
 * Сводит значения цветовой схемы из `view` выгрузки к обычным записям `variations`: корневой `view[k]` — одиночная
 * запись вариации схемы со стилем из `binding` записи, `variations[i].view[k]` — пересечение `variations[i].binding` и
 * `binding` записи. Ключ записи — `authoredId` значения, стилем он служит только у записи без `binding`. Вариация, на
 * которую ссылаются записи `view`, — вариация схемы и при типе `enum` в выгрузке: её вид становится `view`.
 * Конфигурация без `view` возвращается как есть.
 */
export const normalizeNativeView = (native: NativeConfig): NativeConfig => {
    const hasView =
        Object.keys(native.view ?? {}).length > 0 ||
        (native.variations ?? []).some((entry) => Object.keys(entry.view ?? {}).length > 0);
    if (!hasView) {
        return native;
    }
    const bindings = native.bindings ?? [];
    const viewEntries = [
        ...Object.values(native.view ?? {}),
        ...(native.variations ?? []).flatMap((entry) => Object.values(entry.view ?? {})),
    ];
    const schemeNames = new Set(viewEntries.flatMap((entry) => (entry.binding ?? []).map((ref) => ref.name)));
    const normalizedBindings = bindings.map((binding): NativeBinding =>
        schemeNames.has(binding.name) && binding.type !== 'view' ? { ...binding, type: 'view' } : binding,
    );
    const scheme = colorScheme(normalizedBindings).colorSchemeVariationID;
    const refOf = (key: string, entry: NativeViewEntry, where: string): NativeBindingRef[] => {
        if (entry.binding && entry.binding.length > 0) return entry.binding;
        if (!scheme) {
            throw new Error(`view entry "${key}"${where} has no binding, and the config has no color scheme variation.`);
        }
        return [{ name: scheme, value: key }];
    };

    const result: NativeVariationEntry[] = [];
    const byMembers = new Map<string, NativeVariationEntry>();
    const add = (entry: NativeVariationEntry) => {
        const key = membersKey(entry.binding);
        const existing = byMembers.get(key);
        if (existing) {
            existing.props = { ...(existing.props ?? {}), ...(entry.props ?? {}) };
            return;
        }
        byMembers.set(key, entry);
        result.push(entry);
    };
    for (const { view: _view, ...entry } of native.variations ?? []) {
        add({ ...entry, props: { ...(entry.props ?? {}) } });
    }
    for (const [key, entry] of Object.entries(native.view ?? {})) {
        add({ id: key, binding: refOf(key, entry, ''), props: { ...(entry.props ?? {}) } });
    }
    for (const host of native.variations ?? []) {
        for (const [key, entry] of Object.entries(host.view ?? {})) {
            add({
                id: `${host.id}.${key}`,
                binding: [...host.binding, ...refOf(key, entry, ` of variation "${host.id}"`)],
                props: { ...(entry.props ?? {}) },
            });
        }
    }

    const { view: _rootView, ...rest } = native;
    return { ...rest, ...(native.bindings ? { bindings: normalizedBindings } : {}), variations: result };
};

/**
 * Стили вариации так, как их видит генератор: перечисленные в `bindings[].values`, а у булевой вариации, чьи значения
 * не перечислены, — `true` (есть у флага всегда) и значения её одиночных записей. Флаг — единственный стиль `true`.
 */
const variationStyleValues = (binding: NativeBinding, entries: NativeVariationEntry[]): Array<string | boolean> =>
    binding.values ??
    [
        ...new Set(
            [
                true,
                ...entries
                    .filter((entry) => entry.binding.length === 1 && entry.binding[0].name === binding.name)
                    .map((entry) => entry.binding[0].value),
            ].map(String),
        ),
    ].map((value) => (value === 'true' ? true : value));

/**
 * Отказ до записи файлов, если вариация отдаст ядру значение, которого его проп не принимает: имя вариации — проп
 * ядра, имя стиля — его значение (`variationCoreProblem`). Стили вариации — те же, что получит конфиг
 * (`variationStyleValues`): булева вариация с записями `true` и `false` не флаг.
 */
export const assertVariationsFitCore = (name: string, natives: NativeConfig[], apiMeta: ApiMetaComponent | undefined) => {
    for (const native of natives) {
        for (const binding of native.bindings ?? []) {
            const styles = variationStyleValues(binding, native.variations ?? []).map(String);
            const problem = variationCoreProblem(apiMeta, { name: binding.name, styles });
            if (problem) {
                throw new Error(
                    `Component ${name}: variation "${binding.name}" conflicts with core prop "${problem.coreProp}": ` +
                        `${describeVariationProblem(problem)}. Rename the variation or its styles, or declare the prop ` +
                        'in runtimeProps of the core.',
                );
            }
        }
    }
};

/** Конфигурация одного appearance в модели генератора. */
const toConfig = (styleName: string, native: NativeConfig): Config => {
    const bindings = native.bindings ?? [];
    const entries = native.variations ?? [];
    const single = entries.filter((entry) => entry.binding.length === 1);

    const variations = bindings.map((binding) => {
        const own = single.filter((entry) => entry.binding[0].name === binding.name);
        // У булевой вариации значения не перечислены, а запись без свойств native-формат не хранит.
        // Стиль `true` у флага есть всегда, как в legacy-модели: генератор пишет его и пустым.
        const values = variationStyleValues(binding, entries);
        const styles: StyleConfig[] = values.map((value) => {
            const entry = own.find((item) => String(item.binding[0].value) === String(value));
            return {
                name: String(value),
                id: styleId(binding.name, value),
                intersections: null,
                props: Object.entries(entry?.props ?? {}).map(([name, prop]) => toPropConfig(name, prop)),
            };
        });
        return { id: binding.name, styles };
    });

    const combinations = entries
        .filter((entry) => entry.binding.length > 1)
        .map((entry) => ({
            styleIDs: entry.binding.map(({ name, value }) => styleId(name, value)).sort(),
            props: Object.entries(entry.props ?? {}).map(([name, prop]) => toPropConfig(name, prop)),
        }));

    return {
        name: styleName,
        id: styleName,
        config: {
            // Выключенный по умолчанию флаг (`defaultValue = false` булевой вариации) в `defaults` не выводится.
            defaultVariations: bindings
                .filter((binding) => binding.defaultValue !== undefined)
                .filter((binding) => !(binding.type === 'boolean' && String(binding.defaultValue) === 'false'))
                .map((binding) => ({ variationID: binding.name, styleID: styleId(binding.name, binding.defaultValue!) })),
            invariantProps: Object.entries(native.props ?? {}).map(([name, prop]) => toPropConfig(name, prop)),
            variations,
            ...(combinations.length > 0 ? { combinations } : {}),
            ...colorScheme(bindings),
        },
    };
};

/** Все значения конфигурации: инварианты, вариации и сочетания. */
const valuesOf = (native: NativeConfig): Array<[string, NativeValue]> => [
    ...Object.entries(native.props ?? {}),
    ...(native.variations ?? []).flatMap((entry) => Object.entries(entry.props ?? {})),
];

/**
 * API компонента: свойства со значениями и их web-параметры.
 *
 * Web-параметры берутся из аннотаций токенов: параметры с `state` генератор выводит сам
 * суффиксом от базового имени, поэтому в маппинг идут только базовые и части типографики.
 * Свойство без единого web-параметра в API не попадает — генератор пропустил бы его так же.
 */
const toApi = (
    natives: Array<{ styleName: string; native: NativeConfig }>,
    apiMeta: ApiMetaComponent | undefined,
    templates: Map<string, WebAdapterStyle>,
): ComponentAPI[] => {
    const typeByProperty = new Map<string, string>();
    for (const { native } of natives) {
        for (const [name, value] of valuesOf(native)) {
            if (!typeByProperty.has(name)) typeByProperty.set(name, value.type);
        }
    }
    // Шаблон параметра принадлежит конфигурации, а API в модели генератора один на компонент: в API лежат шаблоны,
    // выбранные без имени конфигурации, и шаблоны конфигураций, которые от них отличаются (`clear` у Range).
    // Выбор записи адаптера — общее правило `configurationPairTemplates` модуля `web-mapping`.
    const styles = Object.fromEntries(templates);
    const adjustmentOf = ({ base, byVariation }: ReturnType<typeof configurationPairTemplates>): ConfigurationAdjustment => ({
        adjustment: base ?? null,
        ...(byVariation ? { variationAdjustments: byVariation } : {}),
    });
    const templateOf = (
        property: string,
        param: string,
    ): Pick<WebToken, 'adjustment' | 'variationAdjustments' | 'configurationAdjustments'> => {
        const common = configurationPairTemplates(styles, undefined, property, param);
        const own: Record<string, ConfigurationAdjustment> = {};
        for (const { styleName } of natives) {
            const pair = configurationPairTemplates(styles, styleName, property, param);
            if (pair.base !== common.base || JSON.stringify(pair.byVariation) !== JSON.stringify(common.byVariation)) {
                own[styleName] = adjustmentOf(pair);
            }
        }
        return { ...adjustmentOf(common), ...(Object.keys(own).length > 0 ? { configurationAdjustments: own } : {}) };
    };

    return [...typeByProperty]
        .map(([name, type]): ComponentAPI | null => {
            const params = basePropertyParams(apiMeta, name);
            const web = params.map((param) => ({ name: param.paramName, ...templateOf(name, param.paramName) }));
            if (web.length === 0) {
                return null;
            }
            // Рантайм-проп определяет мета ядра: его значение в конфиг не пишется при любом типе в выгрузке.
            const isRuntime = params.some((param) => param.type === RUNTIME_PROP_TYPE);
            return {
                id: name,
                name,
                type: isRuntime ? 'enum' : toPropType(type),
                variations: null,
                platformMappings: { xml: null, compose: null, ios: null, web },
            };
        })
        .filter((item): item is ComponentAPI => item !== null);
};

/**
 * Читает выгрузку и web-маппинги и возвращает метаданные генератора в порядке `meta.json`.
 *
 * Компонент без маппингов в пакете компонентов не отклоняется: он попадает в пакет без API,
 * и генератор пишет для него обёртку над базовым конфигом ядра.
 */
export async function readComponentsMeta({
    componentsDirectory,
    webAdapter,
    apiMeta,
}: ComponentSourcePaths): Promise<Meta[]> {
    const packageMeta = await readJson<PackageMeta>(join(componentsDirectory, 'meta.json'));
    const adapter = new Map(webAdapter.map((entry) => [entry.componentName, entry]));

    const apiMetaByName = new Map(apiMeta.map((component) => [component.componentName, component]));
    const nameOf = (kebab: string) => adapter.get(kebab)?.name ?? toComponentName(kebab);

    const order: string[] = [];
    const configsByComponent = new Map<string, Array<{ styleName: string; native: NativeConfig }>>();
    for (const entry of packageMeta.components) {
        if (!configsByComponent.has(entry.componentName)) {
            order.push(entry.componentName);
            configsByComponent.set(entry.componentName, []);
        }
        configsByComponent.get(entry.componentName)!.push({
            styleName: entry.styleName,
            native: normalizeNativeView(await readJson<NativeConfig>(join(componentsDirectory, entry.config))),
        });
    }

    return order.map((kebab) => {
        const name = nameOf(kebab);
        const entry = adapter.get(kebab);
        const natives = configsByComponent.get(kebab)!;
        const templates = new Map(Object.entries(entry?.styles ?? {}));
        assertVariationsFitCore(
            name,
            natives.map(({ native }) => native),
            apiMetaByName.get(name),
        );
        const runtimeProps = runtimeKeysOf(apiMetaByName.get(name));
        const bindingNames = [...new Set(natives.flatMap(({ native }) => (native.bindings ?? []).map((item) => item.name)))];

        return {
            name,
            description: entry?.description ?? '',
            deps: composeOf(entry, webAdapter).map((child, index) => ({
                childId: child.id,
                childName: child.name,
                type: 'compose' as const,
                order: index,
            })),
            sources: {
                api: toApi(natives, apiMetaByName.get(name), templates),
                variations: bindingNames.map((variation) => ({ id: variation, name: variation })),
                configs: natives.map(({ styleName, native }) => toConfig(styleName, native)),
                ...(runtimeProps.length > 0 ? { runtimeProps } : {}),
            },
        };
    });
}
