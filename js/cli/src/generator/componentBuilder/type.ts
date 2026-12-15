import type { TemplatesByVariation } from '../../web-mapping/index.ts';
import type { RuntimeKey } from '../../web-mapping/index.ts';
import type {
    ColorProp,
    DimensionProp,
    EnumProp,
    FloatProp,
    IntegerProp,
    ShadowProp,
    ShapeProp,
    TypographyProp,
    ValueProp,
} from './props/index.ts';


// type ConfigTokenFields<T extends ConfigToken> = {
//     [K in Exclude<keyof T, 'name'>]: T[K];
// };

// export interface DynamicConfig {
//     defaults: {
//         [k: string]: string | boolean;
//     };
//     variations?: {
//         [k: string]: {
//             [k: string]: PolymorphicClassName;
//         };
//     };
//     invariants?: PolymorphicClassName;
// }

// ТИПЫ ПО ФАЙЛАМ

/** `enum` — рантайм-проп ядра: значение уходит в служебный проп `_runtimeProps` компонента, а не в CSS-переменную. */
export type PropType = 'color' | 'dimension' | 'enum' | 'float' | 'integer' | 'shadow' | 'shape' | 'typography' | 'value';

export type PropState = 'hovered' | 'pressed'; //| 'disabled' | 'loading' | 'focused';

export type Intersections = Record<string, string[]>;

export type PropUnion =
    | ColorProp
    | FloatProp
    | IntegerProp
    | ShadowProp
    | ShapeProp
    | DimensionProp
    | EnumProp
    | TypographyProp
    | ValueProp;

/** Шаблоны web-параметра одной конфигурации: базовый и по значению вариации. */
export interface ConfigurationAdjustment {
    adjustment: string | null;
    /** Шаблоны по значению вариации из `variationTemplates` web-адаптера: вариация → значение → шаблон. */
    variationAdjustments?: TemplatesByVariation;
}

export interface WebToken extends ConfigurationAdjustment {
    name: string;
    /**
     * Шаблоны конфигураций, отличные от выбранных без имени конфигурации: имя конфигурации → шаблоны
     * (`styles.clear` web-адаптера у Range). Конфигурация без записи берёт `adjustment` и `variationAdjustments`.
     */
    configurationAdjustments?: Record<string, ConfigurationAdjustment>;
}

export interface PlatformTokens {
    xml: string | null;
    compose: string | null;
    ios: string | null;
    web: WebToken[] | null;
}

export interface ComponentAPI {
    id: string;
    name: string;
    type: PropType;
    description?: string;
    variations: string[] | null;
    platformMappings: PlatformTokens;
}

export interface ComponentVariation {
    id: string;
    name: string;
}

export interface DefaultVariationConfig {
    variationID: string;
    styleID: string;
}

export interface State {
    state: PropState[];
    value?: string;
}

export interface PropConfig {
    id: string;
    value?: string | number;
    states?: State[] | null;
    adjustment?: string | number;
}

export interface StyleConfig {
    name: string;
    id: string;
    intersections: Intersections | null;
    props: PropConfig[] | null;
}

export interface VariationConfig {
    id: string;
    styles?: StyleConfig[];
}

/** Значения свойств под сочетанием стилей нескольких вариаций. */
export interface CombinationConfig {
    styleIDs: string[];
    props: PropConfig[];
}

export interface ComponentConfig {
    defaultVariations: DefaultVariationConfig[];
    invariantProps: PropConfig[];
    variations: VariationConfig[];
    combinations?: CombinationConfig[];
    /** Вариация с ролью цветовой схемы (`bindings[].type = 'view'` native-конфигурации): в дереве она последняя. */
    colorSchemeVariationID?: string;
}

export interface ComponentDep {
    childId: string;
    childName: string | null;
    type: 'compose' | 'reuse';
    order: number | null;
}

export interface Config {
    name: string;
    id: string;
    config: ComponentConfig;
}

export interface Sources {
    api: ComponentAPI[];
    variations: ComponentVariation[];
    configs: Config[];
    /** Рантайм-пропсы компонента из API-меты, независимо от значений в конфигурациях. */
    runtimeProps?: RuntimeKey[];
}

export interface Meta {
    name: string;
    description: string;
    deps?: ComponentDep[];
    sources: Sources;
}


export interface ThemeValues {
    getTokenValue(name: string, type: 'color' | 'shape' | 'shadow' | 'typography' | 'fontFamily', platform: 'web'): any;
}

export type WebTokenValues = Record<string, string>;
