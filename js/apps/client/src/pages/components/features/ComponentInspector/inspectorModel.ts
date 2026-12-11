import { numericPropertyTypes } from '../../../../controllers/componentBuilder/propertyTypes';
import { upperFirstLetter } from '@salutejs/plasma-tokens-utils';

import { previewSelection } from '../../../../hooks/useComponentData';
import { humanizeName } from '../../../../utils/text';
import {
    EnumProp,
    Props,
    resolveSelectedProps,
    variationOrder,
    type ComponentAPI,
    type Config,
    type PropType,
    isInvalidEnumValue,
    type PropUnion,
    type SelectedPropOrigin,
} from '../../../../controllers';

/** Выбор сочетания: имя вариации → id выбранного стиля (у флага — id стиля `true`). */
export type Selection = Record<string, string | boolean>;

/** Откуда взято значение свойства: правка записывается туда же. */
export type PropertySource =
    | { kind: 'invariant' }
    | { kind: 'style'; variationID: string; variationName: string; styleID: string; styleName: string }
    /** Пересечение стилей `styleIDs`: значения пишутся сразу редакторским API, а не автосохранением. */
    | { kind: 'combination'; styleIDs: string[]; label: string };

/** Секции в порядке прототипа; свойства без секции уходят в дополнительные группы. */
export const INSPECTOR_SECTIONS = [
    'Size',
    'Layout',
    'Color',
    'Text',
    'Border',
    'Appearance',
    'Effects',
    'Icons',
    'Nested styles',
] as const;

export type InspectorSection = (typeof INSPECTOR_SECTIONS)[number] | 'Additional';

/** Заголовки секций на экране: в коде и требованиях секции называются по-английски. */
export const SECTION_TITLES: Record<InspectorSection, string> = {
    Size: 'Размер',
    Layout: 'Расположение',
    Color: 'Цвет',
    Text: 'Текст',
    Border: 'Обводка',
    Appearance: 'Форма',
    Effects: 'Эффекты',
    Icons: 'Иконки',
    'Nested styles': 'Вложенные стили',
    Additional: 'Поведение',
};

/**
 * Секции, чьи свойства показываются только заданными: пустые строки им не строятся. Исключение — рантайм-пропсы
 * (`enum`) в группе «Поведение»: их пустая строка — список значений, в который можно выбрать значение.
 */
export const isSetOnlySection = (section: InspectorSection, type?: PropType) =>
    (section === 'Additional' && type !== 'enum') || section === 'Nested styles';

export interface InspectorProperty {
    prop: PropUnion;
    source: PropertySource;
    section: InspectorSection;
    /** Значение задано в источнике; незаданное свойство показывается пустой строкой. */
    isSet: boolean;
    /** Свойство привязано к вариации источника; непривязанное привязывается перед первым значением. */
    linked: boolean;
    /**
     * Только у пересечения: значение не задано на нём, а унаследовано от выбранного стиля или меньшего пересечения —
     * подпись этого источника (`size: m`). Такое значение видно, но не сбрасывается: его можно только перекрыть.
     */
    inheritedFrom?: string;
    /** Источники унаследованных состояний по каноническому имени набора. */
    inheritedStateSources?: Record<string, string>;
    /**
     * В превью базовое значение свойства пришло из пересечения со стилем, взятым для невыбранной вариации (у строки
     * инварианта — из стиля или пересечения по умолчанию), и отличается от значения строки: текст для подсказки.
     */
    previewWarning?: string;
    /**
     * Только у `enum`: значение, которое применится при выбранном сочетании, — сведённое значение источников, иначе
     * значение одноимённой вариации, если оно в списке, иначе значение по умолчанию из меты.
     */
    appliedValue?: string;
}

export { humanizeName };

/**
 * Секция свойства по правилу `propertySection` прототипа: первое совпадение сверху вниз. `undefined` — свойство
 * не показывается (тип неизвестен). Сырой CSS (`value`) раскладывается по имени: цвета — в Color, ширина и высота —
 * в Size, остальное — в Layout.
 */
// Порядок правил важен: например, outlineColor относится к обводке, а blurRadius — к эффектам.
const PROPERTY_SECTION_RULES: { section: InspectorSection; type?: PropType; name: RegExp }[] = [
    { section: 'Effects', type: 'shadow', name: /(shadow|blur)/i },
    { section: 'Appearance', type: 'shape', name: /radius/i },
    { section: 'Border', name: /(border|outline|stroke)/i },
    { section: 'Color', type: 'color', name: /(opacity|alpha)/i },
];
const DEDICATED_SECTIONS = new Map<PropType, InspectorSection>([
    ['icon', 'Icons'],
    ['component_style', 'Nested styles'],
]);

export const sectionOf = (type: PropType | undefined, name: string): InspectorSection | undefined => {
    if (type === undefined) return undefined;
    const dedicated = DEDICATED_SECTIONS.get(type);
    if (dedicated) return dedicated;
    const matched = PROPERTY_SECTION_RULES.find((rule) => rule.type === type || rule.name.test(name));
    if (matched) return matched.section;
    if (type === 'value' && /(color|background)/i.test(name)) return 'Color';
    if (type === 'typography') return 'Text';
    if (!numericPropertyTypes.has(type) && type !== 'value') return 'Additional';
    if (/(width|height)$/i.test(name)) return 'Size';
    return 'Layout';
};

/** Строки, которые прототип ставит в начало секции (`primaryOrder`); остальные — по алфавиту подписи. */
const PRIMARY_ORDER = ['width', 'height', 'padding', 'radius', 'typography', 'background', 'text', 'icon'];

export const compareProperties = (a: InspectorProperty, b: InspectorProperty) => {
    const rank = (name: string) => {
        const index = PRIMARY_ORDER.indexOf(name.toLowerCase());
        return index < 0 ? PRIMARY_ORDER.length : index;
    };
    return (
        rank(a.prop.getName()) - rank(b.prop.getName()) ||
        humanizeName(a.prop.getName()).localeCompare(humanizeName(b.prop.getName()))
    );
};

export const propertySection = (prop: PropUnion) => sectionOf(prop.getType(), prop.getName());

/** Аргументы методов `Config` для источника: инварианты — без вариации и стиля. */
export const sourceArgs = (source: PropertySource): [string | undefined, string | undefined] =>
    source.kind === 'style' ? [source.variationID, source.styleID] : [undefined, undefined];

export const sourceLabel = (source: PropertySource) =>
    source.kind === 'invariant'
        ? 'Инвариант'
        : source.kind === 'combination'
          ? source.label
          : `${source.variationName}: ${source.styleName}`;

export const sourceKey = (source: PropertySource) =>
    source.kind === 'invariant'
        ? 'invariant'
        : source.kind === 'combination'
          ? `combination:${source.styleIDs.join('+')}`
          : `${source.variationID}:${source.styleID}`;

/** Выбранные стили в порядке «Variants»: вариация без выбора («не выбрано») и выключенный флаг не входят. */
const selectedStyles = (config: Config, selection: Selection) =>
    orderedVariations(config).flatMap((variation) => {
        const styleID = selection[variation.getName()];
        const style = typeof styleID === 'string' ? variation.getStyle(styleID) : undefined;
        return style ? [{ variation, style }] : [];
    });

/**
 * Источник правки по выбору в «Variants»: ничего не выбрано — инвариант, одно значение — его стиль, два и больше —
 * пересечение выбранных стилей.
 */
export const editSource = (config: Config, selection: Selection): PropertySource => {
    const styles = selectedStyles(config, selection);
    if (!styles.length) return { kind: 'invariant' };
    if (styles.length === 1) {
        const [{ variation, style }] = styles;
        return {
            kind: 'style',
            variationID: variation.getID(),
            variationName: variation.getName(),
            styleID: style.getID(),
            styleName: style.getName(),
        };
    }
    // Подпись — в порядке «Variants», как пользователь выбирал стили: `size: xs · view: accent`.
    return {
        kind: 'combination',
        styleIDs: styles.map(({ style }) => style.getID()),
        label: styles.map(({ variation, style }) => `${variation.getName()}: ${style.getName()}`).join(' · '),
    };
};

/** Значения источника: инварианты, свойства стиля или пересечения ровно этих стилей. */
const sourceProps = (config: Config, source: PropertySource) => {
    if (source.kind === 'invariant') return config.getInvariants();
    if (source.kind === 'style') return config.getStyleByVariation(source.variationID, source.styleID)?.getProps();
    return config
        .getCombinations()
        .find(
            (item) =>
                item.styleIDs.length === source.styleIDs.length &&
                item.styleIDs.every((id) => source.styleIDs.includes(id)),
        )?.props;
};

/** Свойство API привязано к вариации стиля: связи приходят именами вариаций, поэтому сравниваются и имя, и ID. */
const isLinked = (item: ComponentAPI, source: PropertySource) =>
    source.kind !== 'style' ||
    Boolean(
        item.variations?.some((variation) => variation === source.variationID || variation === source.variationName),
    );

/** Незаданное свойство: отдельный экземпляр без значения, к модели он не привязан, пока пользователь его не заполнит. */
const emptyProp = (item: ComponentAPI, api: ComponentAPI[]) => new Props([{ id: item.id }], api).getProp(item.id);

/**
 * Строки инспектора для источника правки: одна строка на свойство. Список одинаковый для любого источника — все
 * свойства API компонента (кроме `value`); заданные берут значение источника, остальные показываются пустыми. Ссылки
 * на стили показываются только заданными. Непривязанное к вариации свойство стиля привязывается перед первым значением.
 */
export const collectProperties = (
    config: Config,
    selection: Selection,
    api: ComponentAPI[] = [],
): InspectorProperty[] => {
    const source = editSource(config, selection);
    const rows =
        source.kind === 'combination'
            ? collectCombinationProperties(config, source, api)
            : collectSourceProperties(config, source, api);
    const preview = previewStyleIDs(config, selection);
    // Одно сведение превью на весь инспектор: из него берутся и применённые значения `enum`, и предупреждения.
    const resolved = resolveSelectedProps(config, preview);
    const explicit = new Set(Object.values(selection).filter((id): id is string => typeof id === 'string'));
    return rows.map((row) => {
        const marked = withEnumApplied(config, preview, resolved, row);
        const warning = previewWarning(config, resolved, explicit, marked);
        return warning ? { ...marked, previewWarning: warning } : marked;
    });
};

/** Стили, которые рисует превью: выбор в «Variants» поверх стилей невыбранных вариаций (`previewSelection`). */
const previewStyleIDs = (config: Config, selection: Selection) =>
    Object.values(previewSelection(config, selection)).filter((id): id is string => typeof id === 'string');

/**
 * Стили, которые превью берёт для невыбранных вариаций, по имени вариации: подписи первых пунктов их списков. Считается
 * один раз на блок «Вариации».
 */
export const previewDefaultStyles = (config: Config) => previewSelection(config, {});

/** Значение для подсказки — как в контроле: размер числом с `px`, остальное — сохранённое значение или имя токена. */
const displayValue = (prop: PropUnion) => {
    const value = String(prop.getValue());
    return prop.getType() === 'dimension' && value.trim() !== '' && Number.isFinite(Number(value))
        ? `${value}px`
        : value;
};

/**
 * Предупреждение строки: базовое значение в сведении превью поверх инварианта отличается от значения строки и пришло
 * у строки стиля или пересечения — из пересечения, в которое входит стиль невыбранной вариации (строка может быть
 * пустой); у строки инварианта с заданным значением — из стиля или пересечения: все они взяты по умолчанию.
 * [explicit] — стили, выбранные в «Variants» явно.
 */
const previewWarning = (
    config: Config,
    resolved: ReturnType<typeof resolveSelectedProps>,
    explicit: ReadonlySet<string>,
    row: InspectorProperty,
): string | undefined => {
    const invariantSource = explicit.size === 0;
    const entry = resolved.get(row.prop.getID());
    if (!entry || entry.from.kind === 'invariant' || !hasBase(entry.prop)) return undefined;
    if (invariantSource && !hasBase(row.prop)) return undefined;
    const shown = hasBase(row.prop) ? String(row.prop.getValue()) : undefined;
    if (shown === String(entry.prop.getValue())) return undefined;
    const value = displayValue(entry.prop);
    if (entry.from.kind === 'style') {
        return invariantSource
            ? `В превью ${value} из стиля ${originLabel(config, entry.from)} (по умолчанию)`
            : undefined;
    }
    const ids = new Set(entry.from.combination.styleIDs);
    const defaulted = orderedVariations(config).flatMap((variation) =>
        variation.isFlag()
            ? []
            : (variation.getStyles() ?? [])
                  .filter((style) => ids.has(style.getID()) && !explicit.has(style.getID()))
                  .map((style) => style.getName()),
    );
    if (!defaulted.length) return undefined;
    return `В превью ${value} из пересечения ${originLabel(config, entry.from)} (${defaulted.join(', ')} - по умолчанию)`;
};

const collectSourceProperties = (
    config: Config,
    source: Exclude<PropertySource, { kind: 'combination' }>,
    api: ComponentAPI[],
): InspectorProperty[] => {
    const props = sourceProps(config, source);
    const byId = new Map(api.map((item) => [item.id, item]));
    const set = (props?.getList() ?? []).flatMap((prop): InspectorProperty[] => {
        const section = propertySection(prop);
        const item = byId.get(prop.getID());
        return section ? [{ prop, source, section, isSet: true, linked: !item || isLinked(item, source) }] : [];
    });
    const empty = api.flatMap((item): InspectorProperty[] => {
        const section = sectionOf(item.type, item.name);
        if (!section || isSetOnlySection(section, item.type) || props?.getProp(item.id)) return [];
        const prop = emptyProp(item, api);
        return prop ? [{ prop, source, section, isSet: false, linked: isLinked(item, source) }] : [];
    });
    return [...set, ...empty];
};

const hasBase = (prop: PropUnion | undefined) =>
    prop !== undefined && prop.getValue() !== undefined && prop.getValue() !== null && prop.getValue() !== '';

/**
 * Вариация, чьё имя в оформлении совпадает с ключом рантайм-пропа (`paramName`, например `labelPlacement`): её стиль —
 * запасное значение пропа. Каталожное имя не учитывается: пакет получает проп с именем вариации в оформлении, а ядро
 * читает проп с именем ключа.
 */
const namesakeStyle = (config: Config, paramName: string, styleIDs: readonly string[]) => {
    const variation = config.getVariations().find((item) => item.getName() === paramName);
    if (!variation) return undefined;
    const styles = variation.getStyles() ?? [];
    const defaultID = config
        .getDefaults()
        .find((item) => item.getVariationID() === variation.getID())
        ?.getStyleID();
    return (
        styles.find((style) => styleIDs.includes(style.getID())) ?? styles.find((style) => style.getID() === defaultID)
    )?.getName();
};

/** Значение `enum`, которое применится при выбранных стилях: так же его вычисляют обёртка пакета и плагин превью. */
const withEnumApplied = (
    config: Config,
    styleIDs: readonly string[],
    resolved: ReturnType<typeof resolveSelectedProps>,
    row: InspectorProperty,
): InspectorProperty => {
    if (!(row.prop instanceof EnumProp)) return row;
    const values = row.prop.getValues();
    const entry = resolved.get(row.prop.getID())?.prop;
    const paramName = row.prop.getWebTokens()?.[0]?.name ?? row.prop.getName();
    const namesake = namesakeStyle(config, paramName, styleIDs);
    const applied =
        entry && hasBase(entry)
            ? String(entry.getValue())
            : namesake && values.includes(namesake)
              ? namesake
              : row.prop.getDefaultValue();
    return applied === undefined ? row : { ...row, appliedValue: applied };
};

/** Подпись источника унаследованного значения: стиль `size: m` или стили пересечения в порядке дерева. */
const originLabel = (config: Config, origin: SelectedPropOrigin) => {
    if (origin.kind === 'invariant') return 'Инвариант';
    if (origin.kind === 'style') return `${origin.variation.getName()}: ${origin.style.getName()}`;
    const ids = new Set(origin.combination.styleIDs);
    return orderedVariations(config)
        .flatMap((variation) =>
            (variation.getStyles() ?? [])
                .filter((style) => ids.has(style.getID()))
                .map((style) => `${variation.getName()}: ${style.getName()}`),
        )
        .join(' · ');
};

const sameStyles = (a: string[], b: string[]) => a.length === b.length && a.every((id) => b.includes(id));

/**
 * Строки пересечения: действующие значения выбранных стилей и меньших пересечений (`resolveSelectedProps`, порядок
 * дерева), поверх них — значения самого пересечения. Заданные на пересечении строки сбрасываются, унаследованные
 * помечены источником (`inheritedFrom`), свойства без значения — пустые строки.
 */
const collectCombinationProperties = (
    config: Config,
    source: Extract<PropertySource, { kind: 'combination' }>,
    api: ComponentAPI[],
): InspectorProperty[] => {
    // Строка показывает значение стиля или пересечения — источника, который можно править; инвариант помечается отдельно.
    const resolved = resolveSelectedProps(config, source.styleIDs, { invariant: false });
    const rows = [...resolved.values()].flatMap(({ prop, from, stateSources }): InspectorProperty[] => {
        const section = propertySection(prop);
        if (!section) return [];
        const own =
            from.kind === 'combination' &&
            sameStyles(from.combination.styleIDs, source.styleIDs) &&
            from.combination.props.getProp(prop.getID())?.getValue() !== undefined;
        return [
            {
                prop,
                source,
                section,
                isSet: own,
                linked: true,
                ...(own ? {} : { inheritedFrom: originLabel(config, from) }),
                inheritedStateSources: Object.fromEntries(
                    [...stateSources]
                        .filter(
                            ([, origin]) =>
                                origin.kind !== 'combination' ||
                                !sameStyles(origin.combination.styleIDs, source.styleIDs),
                        )
                        .map(([key, origin]) => [key, originLabel(config, origin)]),
                ),
            },
        ];
    });
    // Недопустимое значение `enum` при сведении отброшено, но на самом пересечении оно видно с пометкой: его можно заменить.
    const invalid = (sourceProps(config, source)?.getList() ?? []).flatMap((prop): InspectorProperty[] => {
        const section = propertySection(prop);
        return section && isInvalidEnumValue(prop) ? [{ prop, source, section, isSet: true, linked: true }] : [];
    });
    const invalidIDs = new Set(invalid.map(({ prop }) => prop.getID()));
    const shown = new Set([...resolved.keys(), ...invalidIDs]);
    const empty = api.flatMap((item): InspectorProperty[] => {
        const section = sectionOf(item.type, item.name);
        if (!section || isSetOnlySection(section, item.type) || shown.has(item.id)) return [];
        const prop = emptyProp(item, api);
        return prop ? [{ prop, source, section, isSet: false, linked: true }] : [];
    });
    return [...rows.filter(({ prop }) => !invalidIDs.has(prop.getID())), ...invalid, ...empty];
};

/** Вариации в порядке «Вариаций» — как уровни дерева «Структуры»: порядок модели, цветовая схема последней. */
export const orderedVariations = (config: Config) => variationOrder(config);

/** Заголовок сочетания: «Chip M Default». `size` пишется заглавными, остальные стили — с заглавной буквы, флаги не пишутся. */
export const combinationTitle = (config: Config, selection: Selection) => {
    const parts = orderedVariations(config).flatMap((variation) => {
        if (variation.isFlag()) return [];
        const styleID = selection[variation.getName()];
        const name = typeof styleID === 'string' ? variation.getStyle(styleID)?.getName() : undefined;
        if (!name) return [];
        return [variation.getName() === 'size' ? name.toUpperCase() : upperFirstLetter(name)];
    });

    return [config.getName(), ...parts].join(' ');
};

/** Стиль сочетания после удаления выбранного: стиль по умолчанию вариации, иначе первый, иначе вариации нет. */
export const fallbackStyle = (config: Config, variationID: string) => {
    const variation = config.getVariation(variationID);
    const defaultID = config
        .getDefaults()
        .find((item) => item.getVariationID() === variationID)
        ?.getStyleID();
    const styles = variation?.getStyles() ?? [];

    return styles.find((style) => style.getID() === defaultID)?.getID() ?? styles[0]?.getID();
};

export const isDefaultStyle = (config: Config, variationID: string, styleID?: string) =>
    Boolean(
        styleID &&
        config.getDefaults().some((item) => item.getVariationID() === variationID && item.getStyleID() === styleID),
    );
