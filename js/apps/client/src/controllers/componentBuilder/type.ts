import type {
    ColorProp,
    DimensionProp,
    FloatProp,
    IconProp,
    IntegerProp,
    ShadowProp,
    ShapeProp,
    EnumProp,
    StyleReferenceProp,
    TypographyProp,
    ValueProp,
} from './props';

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

export type PropType =
    | 'color'
    | 'dimension'
    | 'float'
    /** Целое число без единиц (число колонок сетки). */
    | 'integer'
    /** Иконка: имя в формате данных (`disclosure.down.fill.16`). */
    | 'icon'
    | 'shadow'
    | 'shape'
    | 'typography'
    | 'value'
    /** Ссылка на стиль другого компонента: `<конфигурация>.<стиль>.<стиль>`. */
    | 'component_style'
    /** Рантайм-проп ядра: строка из закрытого списка `values`, передаётся в компонент пропом, а не CSS-переменной. */
    | 'enum';

/** Имя состояния в форме конфигураций (`hovered`, `dragging-over`); набор имён приходит из бандла компонента. */
export type PropState = string;

/**
 * Признак поддержки состояний свойства: имена допустимых состояний и допустимость сочетаний. `null` или его
 * отсутствие — мета признак не сообщила, действует прежнее правило редактора.
 */
export interface StateSupport {
    states: PropState[];
    combinations: boolean;
}

export type Intersections = Record<string, string[]>;

export type PropUnion =
    | ColorProp
    | FloatProp
    | IconProp
    | IntegerProp
    | ShadowProp
    | ShapeProp
    | DimensionProp
    | TypographyProp
    | ValueProp
    | StyleReferenceProp
    | EnumProp;

export interface WebToken {
    name: string;
}

export interface PlatformTokens {
    xml: string | null;
    compose: string | null;
    ios: string | null;
    web: WebToken[] | null;
}

export interface ComponentAPI {
    valueOptions?: string[];
    deprecated?: { message?: string };
    id: string;
    name: string;
    type: PropType;
    description?: string;
    variations: string[] | null;
    platformMappings: PlatformTokens;
    stateSupport?: StateSupport | null;
    /** Только у `enum`: допустимые значения в порядке ядра. */
    values?: string[];
    /** Только у `enum`: значение по умолчанию из API-меты ядра. */
    defaultValue?: string;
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
    /** Прозрачность значения 0..1; в Compose-превью накладывается на цвет или градиент. */
    alpha?: number;
}

export interface PropConfig {
    id: string;
    value?: string | number;
    states?: State[] | null;
    adjustment?: string | number;
    /** Прозрачность значения 0..1; в Compose-превью накладывается на цвет или градиент. */
    alpha?: number;
}

export interface StyleConfig {
    name: string;
    id: string;
    intersections: Intersections | null;
    props: PropConfig[] | null;
}

export interface VariationConfig {
    id: string;
    /** Имя вариации в этой конфигурации (отображаемое имя оси); без него — имя вариации из `sources.variations`. */
    name?: string;
    styles?: StyleConfig[];
}

/** Значения свойств под сочетанием стилей нескольких вариаций. */
export interface CombinationConfig {
    authoredId?: string;
    styleIDs: string[];
    props: PropConfig[];
}

export interface ComponentConfig {
    defaultVariations: DefaultVariationConfig[];
    invariantProps: PropConfig[];
    variations: VariationConfig[];
    combinations?: CombinationConfig[];
    /**
     * Вариация с ролью цветовой схемы оформления: её стили перекрывают остальные вариации. `null` — роль не назначена;
     * без поля (прежние данные) роль узнаётся по имени вариации `view`.
     */
    colorSchemeVariationID?: string | null;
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
    /** Конфигурация по умолчанию компонента: её нельзя удалить, она открывается первой. */
    isDefault?: boolean;
    config: ComponentConfig;
}

export interface Sources {
    api: ComponentAPI[];
    variations: ComponentVariation[];
    configs: Config[];
}

export type ComponentPlatform = 'web' | 'compose';

export interface Meta {
    name: string;
    description: string;
    /** Платформа компонента; без значения — `web`. Проставляется клиентом при загрузке. */
    platform?: ComponentPlatform;
    deps?: ComponentDep[];
    /** Родители по зависимости `compose` (`Tabs` у `TabItem`): их стили нужны превью вместе с компонентом. */
    composeParents?: string[];
    preview?: {
        compose?: {
            componentId: string;
            storyId: string;
        };
    };
    sources: Sources;
    /** Устойчивые идентификаторы серверной конфигурации, необходимые для предметного автосохранения. */
    serverBinding?: {
        /** Core, фактически использованный сервером для этой модели. */
        coreReleaseId?: string;
        coreSelectionRevision?: number;
        componentId: string;
        appearanceId: string;
        /** Краткие имена оформлений для разрешения вложенного компонента без чтения всего каталога. */
        appearanceNames?: string[];
    };
}
