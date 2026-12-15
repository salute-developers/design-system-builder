import type { FrameLocator, Locator, Page } from '@playwright/test';
import { STATES } from './matrix.ts';
import type { PointArgs, PointState } from './types.ts';

/** Область поиска вне корня (выпадающие списки в портале): страница Storybook или фрейм плагина. */
export type Scope = Page | FrameLocator;

/** Шаг сценария поведения; выполняется одинаково на обеих сторонах только через локаторы корня. */
export type ScenarioStep = Readonly<{
    name: string;
    run: (root: Locator, scope: Scope) => Promise<void>;
}>;

/** Пара «история Storybook ↔ story web-плагина». */
export type StoryPair = Readonly<{ storybook: string; plugin: string }>;

/** Конфигурация сравнения компонента. */
export type ComponentParityConfig = Readonly<{
    pairs: readonly StoryPair[];
    /**
     * Селектор корня компонента, одинаковый на обеих сторонах. Берётся первое (внешнее) совпадение внутри
     * контейнера истории; классы ядра со сборочными хэшами не используются. Без селектора корнем считается
     * внешний элемент, у которого задана переменная ядра с префиксом `variablePrefix` (`markRoot`).
     */
    root?: string;
    /** Ширина контейнера компонента на обеих сторонах (по умолчанию `400px`). */
    containerWidth?: string;
    /** Основные вариации: их сочетания перебираются полностью (по умолчанию `view` и `size`). */
    primaryVariations?: readonly string[];
    /** Префикс CSS-переменных ядра компонента. */
    variablePrefix: string;
    scenarios?: readonly ScenarioStep[];
    /** Аргументы, закреплённые на обеих сторонах во всех точках (например, `alwaysOpened` выпадающего списка). */
    args?: Readonly<PointArgs>;
    /** Состояния точек (по умолчанию наведение, фокус и нажатие); неинтерактивным компонентам — пусто. */
    states?: readonly PointState[];
    /** Выпадающий или всплывающий слой компонента: сравнивается в каждой точке отдельно от корня. */
    overlay?: OverlayConfig;
}>;

/**
 * Слой компонента. Корень слоя ищется во всём документе стороны (слой может быть в портале) по селектору,
 * одинаковому для обеих сторон; поиск по префиксу переменных не годится — префикс у слоя и поля общий.
 */
export type OverlayConfig = Readonly<{
    selector: string;
    /** Аргументы, которые держат слой открытым; закрепляются как `args` (передаются Storybook при открытии истории). */
    args?: Readonly<PointArgs>;
}>;

/** Конфигурация с заполненными значениями по умолчанию; `marked` — корень ищется по переменным. */
export type ResolvedParityConfig = Required<Omit<ComponentParityConfig, 'overlay'>> &
    Readonly<{ marked: boolean; overlay?: OverlayConfig }>;

export const withDefaults = (config: ComponentParityConfig, markedRoot: string): ResolvedParityConfig => ({
    pairs: config.pairs,
    root: config.root ?? markedRoot,
    containerWidth: config.containerWidth ?? '400px',
    primaryVariations: config.primaryVariations ?? ['view', 'size'],
    variablePrefix: config.variablePrefix,
    scenarios: config.scenarios ?? [],
    // Аргументы открытия слоя закрепляются вместе с остальными: Storybook получает их при открытии истории.
    args: { ...config.args, ...config.overlay?.args },
    states: config.states ?? STATES,
    marked: config.root === undefined,
    ...(config.overlay ? { overlay: config.overlay } : {}),
});

const click = (target: (root: Locator) => Locator): ScenarioStep['run'] => (root) => target(root).click();

const press = (target: (root: Locator) => Locator, key: string): ScenarioStep['run'] => async (root) => {
    await target(root).focus();
    await target(root).press(key);
};

/** Пилотный набор (по сверке Storybook sdds-serv `:7012` и story web-плагина, 2026-12-04). */
const pilotConfigs: Readonly<Record<string, ComponentParityConfig>> = {
    Button: {
        pairs: [{ storybook: 'data-entry-button--default', plugin: 'Default' }],
        root: 'button',
        containerWidth: '400px',
        primaryVariations: ['view', 'size'],
        variablePrefix: '--plasma-button-',
        scenarios: [
            { name: 'нажатие Enter', run: press((root) => root, 'Enter') },
            { name: 'нажатие пробела', run: press((root) => root, 'Space') },
        ],
    },
    TextField: {
        pairs: [{ storybook: 'data-entry-textfield--default', plugin: 'Default' }],
        root: 'div:has(> .input-wrapper)',
        containerWidth: '320px',
        primaryVariations: ['view', 'size'],
        variablePrefix: '--plasma-textfield-',
        scenarios: [
            { name: 'ввод текста', run: async (root) => root.locator('input').first().fill('Проверка ввода') },
            { name: 'очистка', run: async (root) => root.locator('input').first().fill('') },
        ],
    },
    Switch: {
        pairs: [{ storybook: 'data-entry-switch--default', plugin: 'Default' }],
        root: 'label:has(input[role="switch"])',
        containerWidth: '220px',
        primaryVariations: ['size', 'toggleSize'],
        variablePrefix: '--plasma-switch-',
        scenarios: [
            { name: 'переключение щелчком', run: click((root) => root) },
            { name: 'переключение пробелом', run: press((root) => root.locator('input[role="switch"]'), 'Space') },
        ],
    },
    Checkbox: {
        pairs: [{ storybook: 'data-entry-checkbox--default', plugin: 'Default' }],
        root: 'div:has(> input[type="checkbox"])',
        containerWidth: '400px',
        primaryVariations: ['view', 'size'],
        variablePrefix: '--plasma-checkbox-',
        scenarios: [
            { name: 'переключение щелчком', run: click((root) => root.locator('label').first()) },
            { name: 'переключение пробелом', run: press((root) => root.locator('input[type="checkbox"]'), 'Space') },
        ],
    },
    Select: {
        pairs: [
            { storybook: 'data-entry-select--single', plugin: 'Default' },
            { storybook: 'data-entry-select--multiselect', plugin: 'Multiple' },
        ],
        root: 'div:has(> div > div > div > .input-wrapper)',
        containerWidth: '300px',
        primaryVariations: ['view', 'size'],
        variablePrefix: '--plasma-select-',
        scenarios: [
            { name: 'открытие', run: click((root) => root.locator('.input-wrapper').first()) },
            { name: 'выбор пункта', run: async (_root, scope) => scope.getByRole('treeitem').first().click() },
            { name: 'закрытие по Esc', run: async (root) => root.locator('.input-wrapper').first().press('Escape') },
        ],
    },
};


/** Неинтерактивный компонент: наведение, фокус и нажатие не меняют вид, точек состояний нет. */
const STILL: readonly PointState[] = [];

const defaultPairs = (storybook: string): readonly StoryPair[] => [{ storybook, plugin: 'Default' }];

/*
 * Слой (`overlay`) описан только там, где он открыт в обеих историях аргументом или с монтирования: Dropdown,
 * Combobox (`alwaysOpened`), Tooltip (`opened` в истории). Без слоя (сверка 2026-12-07): у Select и Autocomplete нет
 * аргумента открытия ни в Storybook, ни в story плагина; DatePicker и TimePicker в story плагина открываются
 * внутренним состоянием (`useState(false)`), в Storybook — только щелчком; Popover в Storybook закрыт (`opened`
 * по умолчанию не задан), а в story плагина открыт внутренним состоянием без аргумента. Им нужен аргумент открытия
 * в story плагина — отдельная задача.
 */

/** Корень выпадающего списка: содержимое портала floating-ui (`.dropdown-root` у Dropdown, корень списка Combobox). */
const FLOATING_LIST = '[data-floating-ui-portal] > div > div';

/**
 * Остальные компоненты сидов: пара историй по умолчанию, корень по переменным ядра (сверка 2026-12-05).
 * Без конфигурации: части других компонентов без своей истории Storybook sdds-serv (ButtonBase, CalendarDouble,
 * IconTabItem — в истории Tabs нет вкладок-иконок, SegmentGroup, SegmentItem, StepItem); оверлеи, которые история
 * только открывает кнопкой (Drawer, Modal, Overlay, Popover, Popup, Portal, Sheet, Tour), и Loader (история
 * показывает его по кнопке с анимацией загрузки; его части Spinner и ProgressBarCircular сравниваются отдельно);
 * без переменных ядра (Flow, Grid, Group, Image, Price, ViewContainer).
 * Типографика (Text, Heading, Body, Dspl) сравнивается по первой строке истории Typography: в Storybook — размер L
 * (H1), в билдере закреплён тот же стиль размера.
 */
export const genericConfigs: Readonly<Record<string, ComponentParityConfig>> = {
    Accordion: { pairs: defaultPairs('data-display-accordion--default'), variablePrefix: '--plasma-accordion-' },
    Attach: { pairs: defaultPairs('data-entry-attach--default'), variablePrefix: '--plasma-attach-' },
    Autocomplete: { pairs: defaultPairs('data-entry-autocomplete--default'), variablePrefix: '--plasma-autocomplete-' },
    Avatar: { pairs: defaultPairs('data-display-avatar--default'), variablePrefix: '--plasma-avatar-', states: STILL },
    AvatarGroup: { pairs: defaultPairs('data-display-avatargroup--default'), variablePrefix: '--plasma-avatar-', states: STILL },
    Badge: { pairs: defaultPairs('data-display-badge--default'), variablePrefix: '--plasma-badge-', states: STILL },
    Breadcrumbs: { pairs: defaultPairs('navigation-breadcrumbs--default'), variablePrefix: '--plasma-breadcrumbs-' },
    ButtonGroup: { pairs: defaultPairs('data-entry-buttongroup--default'), variablePrefix: '--plasma-button-group-' },
    Calendar: { pairs: defaultPairs('data-entry-calendar--default'), variablePrefix: '--plasma-calendar-' },
    Card: { pairs: defaultPairs('data-display-card--default'), variablePrefix: '--plasma-card-' },
    Carousel: { pairs: defaultPairs('navigation-carousel--default'), variablePrefix: '--plasma-carousel-' },
    Cell: { pairs: defaultPairs('data-display-cell--default'), variablePrefix: '--plasma-cell-' },
    Chip: { pairs: defaultPairs('data-display-chip--default'), variablePrefix: '--plasma-chip-' },
    ChipGroup: { pairs: defaultPairs('data-display-chipgroup--default'), variablePrefix: '--plasma-chip-group-' },
    CodeArea: { pairs: defaultPairs('data-display-codearea--default'), variablePrefix: '--plasma-codearea-' },
    CodeField: { pairs: defaultPairs('data-entry-codefield--default'), variablePrefix: '--plasma-codefield-' },
    CodeInput: { pairs: defaultPairs('data-entry-codeinput--default'), variablePrefix: '--plasma-codeinput-' },
    // Список Combobox и Dropdown — в портале floating-ui внутри области истории на обеих сторонах.
    Combobox: {
        pairs: defaultPairs('data-entry-combobox--single'),
        variablePrefix: '--plasma-combobox-',
        overlay: { selector: FLOATING_LIST, args: { alwaysOpened: true } },
    },
    Counter: { pairs: defaultPairs('data-display-counter--default'), variablePrefix: '--plasma-counter-', states: STILL },
    DatePicker: { pairs: defaultPairs('data-entry-datepicker--default'), variablePrefix: '--plasma-date-picker-' },
    // После `isDouble=true` история Storybook перестаёт отрисовываться до перезагрузки.
    DateTimePicker: {
        pairs: defaultPairs('data-entry-datetimepicker--default'),
        variablePrefix: '--plasma-date-time-picker-',
        args: { isDouble: false },
    },
    Divider: { pairs: defaultPairs('data-display-divider--default'), variablePrefix: '--plasma-divider-', states: STILL },
    // Переменные ядра Dropdown объявлены на корне списка (`.dropdown-root`), а не на обёртке с кнопкой: корень по
    // переменным в Storybook совпал бы со слоем, и ширина контейнера поля легла бы на список. Поле — обёртка кнопки
    // и портала, список сравнивается слоем.
    Dropdown: {
        pairs: defaultPairs('data-entry-dropdown--default'),
        root: 'div:has(> div > button[role="combobox"])',
        variablePrefix: '--plasma-dropdown-',
        overlay: { selector: FLOATING_LIST, args: { alwaysOpened: true } },
    },
    Dropzone: { pairs: defaultPairs('data-entry-dropzone--default'), variablePrefix: '--plasma-dropzone-' },
    EmbedIconButton: { pairs: defaultPairs('data-entry-embediconbutton--default'), variablePrefix: '--plasma-embed-icon-button-' },
    EmptyState: { pairs: defaultPairs('data-entry-emptystate--default'), variablePrefix: '--plasma-empty-state-' },
    File: { pairs: defaultPairs('data-entry-file--default'), variablePrefix: '--plasma-file-' },
    IconButton: { pairs: defaultPairs('data-entry-iconbutton--default'), variablePrefix: '--plasma-icon-button-' },
    Indicator: { pairs: defaultPairs('data-display-indicator--default'), variablePrefix: '--plasma-indicator-', states: STILL },
    InformationWrapper: { pairs: defaultPairs('data-display-informationwrapper--default'), variablePrefix: '--plasma-info-wrapper-' },
    Link: { pairs: defaultPairs('navigation-link--default'), variablePrefix: '--plasma-link-' },
    LinkButton: { pairs: defaultPairs('data-entry-linkbutton--default'), variablePrefix: '--plasma-link-button-' },
    List: { pairs: defaultPairs('data-display-list--default'), variablePrefix: '--plasma-list-' },
    Mask: { pairs: defaultPairs('data-display-mask--default'), variablePrefix: '--plasma-textfield-' },
    Note: { pairs: defaultPairs('data-display-note--default'), variablePrefix: '--plasma-note-', states: STILL },
    Notification: { pairs: defaultPairs('overlay-notification--default'), variablePrefix: '--plasma-notification-' },
    NumberFormat: { pairs: defaultPairs('data-entry-numberformat--default'), variablePrefix: '--plasma-textfield-' },
    NumberInput: { pairs: defaultPairs('data-entry-numberinput--default'), variablePrefix: '--plasma-number-input_' },
    Pagination: { pairs: defaultPairs('navigation-pagination--default'), variablePrefix: '--plasma-pagination-' },
    Progress: { pairs: defaultPairs('overlay-progress--default'), variablePrefix: '--plasma-progress-', states: STILL },
    ProgressBarCircular: { pairs: defaultPairs('overlay-progressbarcircular--default'), variablePrefix: '--plasma-progressbar-circular-', states: STILL },
    Radiobox: { pairs: defaultPairs('data-entry-radiobox--default'), variablePrefix: '--plasma-radiobox-' },
    Range: { pairs: defaultPairs('data-entry-range--default'), variablePrefix: '--plasma-range-' },
    Rating: { pairs: defaultPairs('data-display-rating--default'), variablePrefix: '--plasma-rating-', states: STILL },
    RatingInput: { pairs: defaultPairs('data-entry-ratinginput--default'), variablePrefix: '--plasma-rating-input-' },
    Skeleton: { pairs: defaultPairs('data-display-skeleton--line'), variablePrefix: '--plasma-skeleton-', states: STILL },
    Slider: { pairs: defaultPairs('data-entry-slider--default'), variablePrefix: '--plasma-slider-' },
    Spinner: { pairs: defaultPairs('data-display-spinner--default'), variablePrefix: '--plasma-spinner-', states: STILL },
    Steps: { pairs: defaultPairs('navigation-steps--default'), variablePrefix: '--plasma-step' },
    Table: { pairs: defaultPairs('data-display-table--default'), variablePrefix: '--plasma-table-' },
    TabItem: { pairs: defaultPairs('navigation-tabs--default'), variablePrefix: '--plasma-tab-item-' },
    Tabs: { pairs: defaultPairs('navigation-tabs--default'), variablePrefix: '--plasma-tabs-' },
    TextArea: { pairs: defaultPairs('data-entry-textarea--default'), variablePrefix: '--plasma-textarea-' },
    TextFieldGroup: { pairs: defaultPairs('data-entry-textfieldgroup--default'), variablePrefix: '--plasma-text-field-group-' },
    TextFieldSlider: { pairs: defaultPairs('data-entry-textfieldslider--default'), variablePrefix: '--plasma-textfield-slider-' },
    TimePicker: { pairs: defaultPairs('data-entry-timepicker--default'), variablePrefix: '--plasma-textfield-' },
    Toast: { pairs: defaultPairs('overlay-toast--toast-component'), variablePrefix: '--plasma-toast-' },
    Toolbar: { pairs: defaultPairs('overlay-toolbar--default'), variablePrefix: '--plasma-toolbar-' },
    // Обе истории рисуют сетку открытых подсказок всех расположений; корень и слой — первая ячейка («top-start» с
    // вложенной «left»), слой — подсказка «left».
    Tooltip: {
        pairs: defaultPairs('overlay-tooltip--default'),
        root: '.popover-wrapper > div',
        variablePrefix: '--plasma-tooltip-',
        overlay: { selector: '[role="tooltip"] .popover-root' },
        states: STILL,
    },
    Tree: { pairs: defaultPairs('data-entry-tree--default'), variablePrefix: '--plasma-tree-' },
};

/** Строка истории Typography: класс `with-break-word` ставит ядро при `breakWord` (по умолчанию в обеих историях). */
const typography = (story: string, size?: string): ComponentParityConfig => ({
    pairs: defaultPairs(`data-display-typography--${story}`),
    root: '.with-break-word',
    variablePrefix: '--plasma-typography-',
    // Первая строка истории — размер L (у Heading — H1): тот же стиль закрепляется в билдере.
    args: { breakWord: true, ...(size ? { size } : {}) },
    states: STILL,
});

const typographyConfigs: Readonly<Record<string, ComponentParityConfig>> = {
    Body: typography('body', 'l'),
    Dspl: typography('dspl', 'l'),
    Heading: typography('h'),
    Text: typography('text', 'l'),
};

export const componentConfigs: Readonly<Record<string, ComponentParityConfig>> = {
    ...pilotConfigs,
    ...genericConfigs,
    ...typographyConfigs,
};

/** Компоненты, которые сравниваются без явного списка. */
export const pilotComponents: readonly string[] = ['Button', 'TextField', 'Switch', 'Checkbox', 'Select'];
