import { isInvalidEnumValue, resolveSelectedProps, variationOrder } from '../controllers';
import type { Config, ResolvedStyleReference, Theme } from '../controllers';
import type { PropType, PropUnion } from '../controllers/componentBuilder/type';
import type { JsonValue, PreviewAsset, PreviewSurface } from './types';
import { restorePaletteColor } from '../palette/activePalette';
import { applyPreviewView, type PreviewView } from './viewContainer';

export type ThemeValuePlatform = 'web' | 'android' | 'ios';
/** Платформа компонента: от неё зависят `payload.platform`, значения токенов темы и отбор свойств. */
export type PreviewRendererPlatform = 'COMPOSE' | 'WEB';
export interface PreviewPropertyDraft {
    id: string;
    name: string;
    type: PropType;
    composeParameters: string[];
    hasNonComposeMappings?: boolean;
    /** Web-параметры свойства: по их наличию свойство попадает в payload платформы `WEB`. */
    webParameters?: string[];
    hasNonWebMappings?: boolean;
    value?: string | number;
    states: Array<{ names: string[]; value?: string | number; alpha?: number }>;
    adjustment?: string | number;
    /** Прозрачность 0..1 для literal/token значения; задаётся, только если редактор её поддерживает. */
    alpha?: number;
    /** Идентификатор вложенного стиля из `ComponentPreviewDraft.styles` вместо значения. */
    styleRef?: string;
    /** Идентификатор ресурса из `ComponentPreviewDraft.assets` вместо значения. */
    assetRef?: string;
}
/**
 * Вложенный стиль компонента, на который ссылаются свойства через `styleRef`, или стиль связанного компонента
 * (`variation`/`name`/`default`, `invariant`): из них web-плагин собирает конфиг связанного компонента.
 */
export interface PreviewStyleDraft {
    id: string;
    componentId: string;
    properties: PreviewPropertyDraft[];
    variation?: string;
    name?: string;
    default?: boolean;
    invariant?: boolean;
}
export interface PreviewThemeTokenDraft {
    id: string;
    type: 'color' | 'dimension' | 'shape' | 'typography' | 'fontFamily' | 'gradient' | 'shadow';
    enabled: boolean;
    values: Partial<Record<ThemeValuePlatform, JsonValue>>;
}
/** Ссылки (имя конфигурации и стили) на стили по умолчанию и токены текста; см. `PreviewDefaults`. */
export interface HostDefaults {
    text?: { style?: string; color?: string };
    styles?: { button?: string; switch?: string; spinner?: string };
}
export interface ComponentPreviewDraft {
    componentId: string;
    storyId: string;
    rendererPlatform: PreviewRendererPlatform;
    themeValuePlatform: ThemeValuePlatform;
    themeMode: string;
    componentRevision: number;
    themeRevision: number;
    variationSelections: Record<string, string>;
    invariantProperties: PreviewPropertyDraft[];
    selectedStyleProperties: PreviewPropertyDraft[];
    themeTokens: PreviewThemeTokenDraft[];
    assets: PreviewAsset[];
    /** Вложенные стили; пусто, пока редактор не умеет ссылок на стили. */
    styles?: PreviewStyleDraft[];
    /**
     * Платформа `WEB`: все стили всех вариаций и инварианты самого компонента и связанных с ним (зависимости выбранного
     * и родители по `compose`). Попадают в `styles` целиком, а не по ссылкам.
     */
    relatedStyles?: PreviewStyleDraft[];
    /** Выбранные стили по именам вариаций (`view` → `accent`) для `component.variations`; без них — идентификаторы. */
    componentVariations?: Record<string, string>;
    /** Платформа `WEB`: имя открытой конфигурации (`clear`) для `component.configuration`; по нему плагин выбирает шаблоны. */
    configurationName?: string;
    /** Стили по умолчанию (идентификаторы указывают на `styles`) и токены текста по умолчанию. */
    defaults?: HostDefaults;
    example: { id: string; props: Record<string, JsonValue> };
    surface: PreviewSurface;
}
export interface AssemblyDiagnostic {
    code:
        | 'missing_metadata'
        | 'missing_mapping'
        | 'missing_token'
        | 'disabled_token'
        | 'invalid_reference'
        | 'cycle'
        | 'incompatible_value'
        | 'property_conflict'
        | 'missing_asset';
    message: string;
    path?: string;
    details?: Record<string, JsonValue>;
}
export type DraftResult = { ok: true; draft: ComponentPreviewDraft } | { ok: false; diagnostics: AssemblyDiagnostic[] };

const splitComposeMapping = (mapping?: string | null) =>
    mapping
        ?.split(',')
        .map((value) => value.trim())
        .filter(Boolean) ?? [];

/** Разворачивает ссылку на стиль другого компонента в выбранные стили его конфигурации. */
export type StyleReferenceResolver = (reference: string) => ResolvedStyleReference | undefined;

const MAX_STYLE_REFERENCE_DEPTH = 5;

interface CollectContext {
    resolveStyleReference?: StyleReferenceResolver;
    /** Вложенные стили по идентификатору: им же свойства ссылаются через `styleRef`. */
    styles: Map<string, PreviewStyleDraft>;
}

const projectProperty = (prop: PropUnion): PreviewPropertyDraft => {
    const mappings = prop.getPlatformMappings();
    const composeParameters = splitComposeMapping(mappings?.compose);
    const webParameters = (mappings?.web ?? []).map((param) => param.name);
    const hasNativeMappings = Boolean(mappings?.xml || mappings?.ios);
    return {
        id: prop.getID(),
        name: prop.getName(),
        type: prop.getType()!,
        composeParameters,
        hasNonComposeMappings: hasNativeMappings || webParameters.length > 0,
        webParameters,
        hasNonWebMappings: hasNativeMappings || composeParameters.length > 0,
        value: prop.getValue(),
        states: (prop.getStates() ?? []).map((state) => ({
            names: state.state,
            value: state.value,
            alpha: state.alpha,
        })),
        adjustment: prop.getAdjustment(),
        alpha: prop.getAlpha(),
    };
};

/**
 * Добавляет в контекст стиль, на который указывает ссылка (`basic-button.m.default`), вместе со стилями, на которые
 * ссылается он сам. `false`, если ссылка не разворачивается, зациклена или слишком глубока.
 */
const addReferencedStyle = (reference: string, context: CollectContext, trail: string[]): boolean => {
    const resolved = reference ? context.resolveStyleReference?.(reference) : undefined;
    if (!resolved || trail.length >= MAX_STYLE_REFERENCE_DEPTH || trail.includes(reference)) return false;

    if (!context.styles.has(reference)) {
        // Запись создаётся до обхода: так ссылка стиля на самого себя не приводит к бесконечной рекурсии.
        const style: PreviewStyleDraft = { id: reference, componentId: resolved.config.getName(), properties: [] };
        context.styles.set(reference, style);
        const { invariants, selected } = collectProperties(resolved.config, resolved.selections, context, [
            ...trail,
            reference,
        ]);
        style.properties = [...invariants, ...selected];
    }

    return true;
};

/** Свойство-ссылка на стиль становится `styleRef`; не разворачиваемая ссылка (нет цели, цикл) пропускается. */
const projectWithReferences = (
    prop: PropUnion,
    context: CollectContext,
    trail: string[],
): PreviewPropertyDraft | undefined => {
    const projected = projectProperty(prop);
    if (prop.getType() !== 'component_style') return projected;

    const reference = String(prop.getValue() ?? '');

    if (!addReferencedStyle(reference, context, trail)) return;

    const states = projected.states.filter(({ value }) => addReferencedStyle(String(value ?? ''), context, trail));
    return { ...projected, value: undefined, styleRef: reference, states };
};

/**
 * Свойства конфигурации при выбранных стилях в порядке движка ядра (`resolveSelectedProps`): инварианты, поверх них
 * значения стилей в порядке дерева (цветовая схема последней), поверх них — пересечения, все стили которых выбраны, от
 * меньших к большим и по ключу членов. `selected` — уже сведённые свойства, которые задают стили или пересечения
 * (наложены на инвариант); `invariants` — свойства, заданные только инвариантом. Списки не пересекаются, поэтому
 * порядок их склейки на результат не влияет. Недопустимые значения `enum` отброшены.
 */
const collectProperties = (
    config: Config,
    selections: Record<string, string>,
    context: CollectContext,
    trail: string[],
) => {
    const project = (list: PropUnion[]) => list.flatMap((prop) => projectWithReferences(prop, context, trail) ?? []);

    const styleIDs = config.getVariations().flatMap((variation) => {
        const styleID = selections[variation.getID()];
        return styleID && variation.getStyle(styleID) ? [styleID] : [];
    });
    const editable = resolveSelectedProps(config, styleIDs, { invariant: false });
    const resolved = [...resolveSelectedProps(config, styleIDs).values()].map(({ prop }) => prop);

    return {
        invariants: project(resolved.filter((prop) => !editable.has(prop.getID()))),
        selected: project(resolved.filter((prop) => editable.has(prop.getID()))),
    };
};

const asJsonValue = (value: unknown): JsonValue => JSON.parse(JSON.stringify(value)) as JsonValue;

/**
 * Значение темы для превью. Ссылки на ступени палитры `[type.shade.step][o]` раскрываются по палитре темы с учётом
 * группы токена: у цвета — само значение, у градиента — стопы и фон слоёв. Сплошное значение платформы
 * градиентного семейства (строка или массив из одной строки, не CSS-функция градиента) становится слоем `color`.
 */
const projectThemeValue = (type: string, value: unknown, tokenName: string): JsonValue => {
    if (type === 'color' && typeof value === 'string') return restorePaletteColor(value, -1, tokenName) || value;
    const solid = Array.isArray(value) && value.length === 1 ? value[0] : value;
    const layers =
        type === 'gradient' && typeof solid === 'string' && !/gradient\(/.test(solid)
            ? [{ kind: 'color', background: solid }]
            : value;
    return JSON.parse(JSON.stringify(layers), (_, item: unknown) =>
        type === 'gradient' && typeof item === 'string' && item.startsWith('[')
            ? restorePaletteColor(item, -1, tokenName) || item
            : item,
    ) as JsonValue;
};

/**
 * Стили связанного компонента для `relatedStyles` в порядке перекрытия: инварианты (`<компонент>/invariants`), затем
 * каждый стиль каждой вариации в порядке дерева (`<компонент>/<вариация>/<стиль>`, стиль по умолчанию помечен
 * `default`). Плагин сохраняет этот порядок. Ссылки на стили других компонентов в связанных стилях не разворачиваются.
 */
export const projectComponentStyles = (config: Config): PreviewStyleDraft[] => {
    const component = config.getName();
    // Недопустимое значение `enum` отбрасывается до сведения: плагин его не получает.
    const project = (props: PropUnion[]) =>
        props.filter((prop) => prop.getType() !== 'component_style' && !isInvalidEnumValue(prop)).map(projectProperty);
    const defaults = new Set(config.getDefaults().map((item) => `${item.getVariation()}/${item.getStyle()}`));
    const styles = variationOrder(config).flatMap((variation) =>
        (variation.getStyles() ?? []).map((style): PreviewStyleDraft => {
            const key = `${variation.getName()}/${style.getName()}`;
            return {
                id: `${component}/${key}`,
                componentId: component,
                variation: variation.getName(),
                name: style.getName(),
                ...(defaults.has(key) ? { default: true } : {}),
                properties: project(style.getProps().getList()),
            };
        }),
    );
    return [
        {
            id: `${component}/invariants`,
            componentId: component,
            invariant: true,
            properties: project(config.getInvariants().getList()),
        },
        ...styles,
    ];
};

export interface CreateComponentPreviewDraftOptions {
    config: Config;
    theme: Theme;
    /** Платформа компонента; по умолчанию `COMPOSE`. */
    rendererPlatform?: PreviewRendererPlatform;
    /**
     * Платформа `WEB`: компонент и связанные с ним (`collectRelatedConfigs`), чьи стили целиком уходят в `styles`
     * для сборки конфигов связанных компонентов в плагине.
     */
    relatedConfigs?: Config[];
    previewMetadata?: {
        componentId?: string;
        storyId?: string;
    };
    args: Record<string, unknown>;
    variationSelections?: Record<string, unknown>;
    /** Нужен компонентам со свойствами-ссылками на стили других компонентов (например, `ButtonGroup`). */
    resolveStyleReference?: StyleReferenceResolver;
    /** Стили и текст по умолчанию из темы: рисуют кнопки, Switch и текст историй, у которых своего стиля нет. */
    hostDefaults?: HostDefaults;
    exampleProps?: Record<string, unknown>;
    themeMode: string;
    themeValuePlatform: ThemeValuePlatform;
    /** Вид контейнера превью (`ViewContainer` plasma): подменяет цвета `default`/`inverse` на `on-dark`/`on-light`. */
    view?: PreviewView;
    surface: PreviewSurface;
    assets?: PreviewAsset[];
    /** SVG-ресурс иконки по значению свойства (`disclosure.down.fill.16`); `undefined` — иконки нет в каталоге. */
    resolveIconAsset?: (value: string) => PreviewAsset | undefined;
}

/** Идентификатор SVG-ресурса иконки в `assets`: плагин ищет по нему иконку по значению свойства. */
export const ICON_ASSET_PREFIX = 'icon:';

const collectIconAssets = (
    properties: PreviewPropertyDraft[],
    resolve: ((value: string) => PreviewAsset | undefined) | undefined,
): PreviewAsset[] => {
    const assets = new Map<string, PreviewAsset>();
    for (const property of properties) {
        if (property.type !== 'icon' || typeof property.value !== 'string' || !property.value) continue;
        const asset = resolve?.(property.value);
        if (asset) assets.set(asset.id, { ...asset, id: `${ICON_ASSET_PREFIX}${property.value}` });
    }
    return [...assets.values()];
};

export const createComponentPreviewDraft = ({
    config,
    theme,
    rendererPlatform = 'COMPOSE',
    relatedConfigs = [],
    previewMetadata,
    args,
    variationSelections: explicitVariationSelections,
    resolveStyleReference,
    hostDefaults,
    exampleProps: explicitExampleProps,
    themeMode,
    themeValuePlatform,
    view = 'default',
    surface,
    assets = [],
    resolveIconAsset,
}: CreateComponentPreviewDraftOptions): DraftResult => {
    const metadata = previewMetadata ?? config.getPreviewMetadata();
    const diagnostics: AssemblyDiagnostic[] = [];
    if (!metadata.componentId || !metadata.storyId) {
        diagnostics.push({
            code: 'missing_metadata',
            message:
                rendererPlatform === 'WEB'
                    ? 'Web component/story metadata is unavailable'
                    : 'Stable Compose component/story metadata is unavailable',
        });
    }

    const variationSelections: Record<string, string> = {};
    const variationNames = new Set<string>();
    for (const variation of config.getVariations()) {
        variationNames.add(variation.getName());
        const selected =
            (typeof explicitVariationSelections?.[variation.getName()] === 'string'
                ? explicitVariationSelections[variation.getName()]
                : typeof args[variation.getName()] === 'string'
                  ? args[variation.getName()]
                  : undefined) ??
            config
                .getDefaults()
                .find((item) => item.getVariationID() === variation.getID())
                ?.getStyleID();
        if (typeof selected !== 'string') continue;
        // Выключенный флаг (`pilled`) в редакторе — отсутствие аргумента: при явном наборе выбранных вариаций
        // его нельзя возвращать к стилю по умолчанию.
        const flagIsOff =
            variation.isFlag() &&
            explicitVariationSelections !== undefined &&
            typeof explicitVariationSelections[variation.getName()] !== 'string';
        if (flagIsOff) continue;
        variationSelections[variation.getID()] = selected;
    }
    const context: CollectContext = { resolveStyleReference, styles: new Map() };
    const { invariants, selected: selectedStyleProperties } = collectProperties(
        config,
        variationSelections,
        context,
        [],
    );
    // Стили по умолчанию, которые не разворачиваются (нет конфигурации в дизайн-системе), просто не передаются.
    const requestedStyles = Object.entries(hostDefaults?.styles ?? {}) as Array<[string, string | undefined]>;
    const defaultStyles = Object.fromEntries(
        requestedStyles.filter(([, reference]) => reference && addReferencedStyle(reference, context, [])),
    ) as NonNullable<HostDefaults['styles']>;
    const defaults: HostDefaults | undefined =
        hostDefaults && (hostDefaults.text || Object.keys(defaultStyles).length)
            ? {
                  ...(hostDefaults.text ? { text: hostDefaults.text } : {}),
                  ...(Object.keys(defaultStyles).length ? { styles: defaultStyles } : {}),
              }
            : undefined;
    const exampleProps = Object.fromEntries(
        Object.entries(explicitExampleProps ?? args)
            .filter(([name]) => explicitExampleProps !== undefined || !variationNames.has(name))
            .map(([name, value]) => [name, asJsonValue(value)]),
    );
    const themeTokens: PreviewThemeTokenDraft[] = [];
    for (const [type, tokens] of Object.entries(theme.getTokens())) {
        if (!['color', 'shape', 'spacing', 'typography', 'fontFamily', 'gradient', 'shadow'].includes(type)) continue;
        for (const token of tokens) {
            themeTokens.push({
                id: token.getName(),
                type: type === 'spacing' ? 'dimension' : (type as PreviewThemeTokenDraft['type']),
                enabled: token.getEnabled(),
                values: {
                    web: projectThemeValue(type, token.getValue('web'), token.getName()),
                    android: projectThemeValue(type, token.getValue('android'), token.getName()),
                    ios: projectThemeValue(type, token.getValue('ios'), token.getName()),
                },
            });
        }
    }
    if (diagnostics.length) return { ok: false, diagnostics };
    const isWeb = rendererPlatform === 'WEB';
    const relatedStyles = isWeb ? relatedConfigs.flatMap(projectComponentStyles) : [];
    const componentVariations = isWeb
        ? Object.fromEntries(
              config.getVariations().flatMap((variation) => {
                  const styleID = variationSelections[variation.getID()];
                  const style = styleID ? variation.getStyle(styleID) : undefined;
                  return style ? [[variation.getName(), style.getName()]] : [];
              }),
          )
        : undefined;
    const configurationName = isWeb ? config.getAppearanceName() || undefined : undefined;
    return {
        ok: true,
        draft: {
            componentId: metadata.componentId!,
            storyId: metadata.storyId!,
            rendererPlatform,
            themeValuePlatform,
            themeMode,
            componentRevision: config.getRevision(),
            themeRevision: theme.getRevision(),
            variationSelections,
            invariantProperties: invariants,
            selectedStyleProperties,
            themeTokens: applyPreviewView(themeTokens, view),
            assets: [
                ...assets,
                ...collectIconAssets(
                    [
                        ...invariants,
                        ...selectedStyleProperties,
                        ...[...context.styles.values()].flatMap((s) => s.properties),
                    ],
                    resolveIconAsset,
                ),
            ],
            ...(context.styles.size ? { styles: [...context.styles.values()] } : {}),
            ...(relatedStyles.length ? { relatedStyles } : {}),
            ...(componentVariations ? { componentVariations } : {}),
            ...(configurationName ? { configurationName } : {}),
            ...(defaults ? { defaults } : {}),
            example: { id: metadata.storyId!, props: exampleProps },
            surface,
        },
    };
};
