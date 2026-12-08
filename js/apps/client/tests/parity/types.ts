/** Значение аргумента истории Storybook или story плагина. */
export type ArgValue = string | number | boolean | null | undefined;

/** Набор аргументов точки: имя аргумента Storybook → значение. */
export type PointArgs = Record<string, ArgValue>;

/** Условие `if` аргумента Storybook (семантика `includeConditionalArg`). */
export type ArgCondition = Readonly<{
    arg?: string;
    global?: string;
    truthy?: boolean;
    eq?: unknown;
    neq?: unknown;
    exists?: boolean;
}>;

/** Аргумент истории Storybook в том виде, в каком его читает инструмент. */
export type StoryArgType = Readonly<{
    name: string;
    /** `boolean`, `enum` (есть список значений) или `other`. */
    kind: 'boolean' | 'enum' | 'other';
    options?: readonly string[];
    condition?: ArgCondition;
}>;

/** Загруженная история Storybook. */
export type StoryMeta = Readonly<{
    storyId: string;
    argTypes: readonly StoryArgType[];
    initialArgs: PointArgs;
}>;

/** Элемент управления панели «Предпросмотр» редактора билдера — аргумент story плагина. */
export type BuilderArg = Readonly<{
    /** Имя аргумента после обратного перевода псевдонимов протокола (`storyVariant` → `variant`). */
    name: string;
    label: string;
    kind: 'boolean' | 'enum' | 'text';
    options?: readonly string[];
    value: ArgValue;
}>;

/** Модель компонента в редакторе билдера, прочитанная из инспектора. */
export type BuilderComponentModel = Readonly<{
    configurations: readonly string[];
    /** Вариация → стили; первым идёт стиль по умолчанию. */
    variations: Readonly<Record<string, readonly string[]>>;
    variationLabels: Readonly<Record<string, string>>;
    defaults: Readonly<Record<string, string>>;
    args: readonly BuilderArg[];
    stories: readonly string[];
}>;

/** Вид находки отчёта. */
export type FindingKind =
    | 'unpaired-story'
    | 'style-missing-in-builder'
    | 'style-missing-in-storybook'
    | 'prop-missing-in-builder'
    | 'prop-missing-in-storybook'
    | 'default-differs'
    | 'appearance-not-passed'
    | 'hidden-arg-passed'
    | 'condition-unsatisfiable'
    | 'variation-missing-in-storybook'
    | 'unmatched-component';

/** Находка уровня компонента или пары историй. */
export type Finding = Readonly<{
    kind: FindingKind;
    component: string;
    story?: string;
    subject: string;
    detail: string;
}>;

/** Состояние, которое снимается действием указателя или клавиатуры. */
export type PointState = 'hover' | 'focus' | 'active';

/** Точка матрицы сравнения. */
export type MatrixPoint = Readonly<{
    id: string;
    kind: 'combination' | 'variation' | 'prop' | 'state' | 'full';
    appearance: string;
    /** Вариация билдера → стиль. */
    variations: Readonly<Record<string, string>>;
    /** Аргументы Storybook, отличные от исходных, включая вариации и управляющие аргументы. */
    args: PointArgs;
    state?: PointState;
    label: string;
    /** Ссылка на находку уровня компонента, которой объясняются расхождения точки. */
    explainedBy?: FindingKind;
}>;

/** Сопоставление пары историй. */
export type PairMapping = Readonly<{
    component: string;
    storybookStory: string;
    pluginStory: string;
    /** Вариация билдера → имя аргумента Storybook (или `undefined`, если вариации нет в истории). */
    variationArgs: Readonly<Record<string, string | undefined>>;
    /** Вариация билдера → стили, общие для обеих сторон; первым — стиль по умолчанию точки. */
    variationStyles: Readonly<Record<string, readonly string[]>>;
    appearances: readonly string[];
    defaultAppearance: string;
    /** Пропсы, общие для обеих сторон: имя Storybook → описание. */
    props: readonly StoryArgType[];
    /** Исходные аргументы точки: значения Storybook для общих аргументов. */
    baseArgs: PointArgs;
    /** Аргумент Storybook → поле панели «Предпросмотр» билдера (общие аргументы, кроме вариаций). */
    builderArgs: Readonly<Record<string, BuilderArg>>;
    argTypes: readonly StoryArgType[];
    findings: readonly Finding[];
}>;
