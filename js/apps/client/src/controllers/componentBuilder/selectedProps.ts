import type { Combination, Config } from './config';
import type { PropUnion } from './type';
import type { Style } from './style';
import type { Variation } from './variation';
import { EnumProp } from './props/enum';
import { stateKey } from './props/prop';

const COLOR_SCHEME = 'view';

/**
 * Вариация — цветовая схема: по роли оформления из модели редактора. Только у данных без роли (прежний сервер,
 * локальные данные) роль узнаётся по имени вариации `view` в каталоге: переименование в конфигурации её не снимает.
 */
export const isColorSchemeVariation = (config: Config, variation: Variation) => {
    const role = config.getColorSchemeVariationID();
    if (role !== undefined && role !== null) return role === variation.getID();
    return (
        (config.getCatalogVariationNames().get(variation.getID()) ?? variation.getName()).toLowerCase() === COLOR_SCHEME
    );
};

/**
 * Порядок вариаций как у уровней дерева «Структуры»: вариации в порядке модели, цветовая схема последней. Он же —
 * приоритет значений: стиль вариации ниже в дереве перекрывает значения вышестоящих.
 */
export const variationOrder = (config: Config): Variation[] => {
    const variations = config.getVariations();
    return [
        ...variations.filter((variation) => !isColorSchemeVariation(config, variation)),
        ...variations.filter((variation) => isColorSchemeVariation(config, variation)),
    ];
};

/**
 * Ключ членов пересечения: строки `<имя вариации в конфигурации>=<имя стиля>`, отсортированные и соединённые `|`.
 * Сравнение — по кодовым единицам UTF-16 (`<`), без учёта локали: так же упорядочивают генератор и движок ядра.
 */
export const combinationKey = (config: Config, styleIDs: readonly string[]) => {
    const ids = new Set(styleIDs);
    return (
        config
            .getVariations()
            .flatMap((variation) =>
                (variation.getStyles() ?? [])
                    .filter((style) => ids.has(style.getID()))
                    .map((style) => `${variation.getName()}=${style.getName()}`),
            )
            // Сортировка строк по умолчанию сравнивает кодовые единицы UTF-16.
            .sort()
            .join('|')
    );
};

/**
 * Пересечения в порядке применения: от меньших к большим, при равной длине — по возрастанию ключа членов. Ключ
 * считается один раз на пересечение, а не на каждое сравнение.
 */
const orderCombinations = (config: Config, combinations: Combination[]) =>
    combinations
        .map((combination) => ({ combination, key: combinationKey(config, combination.styleIDs) }))
        .sort(
            (a, b) =>
                a.combination.styleIDs.length - b.combination.styleIDs.length ||
                (a.key < b.key ? -1 : a.key > b.key ? 1 : 0),
        )
        .map(({ combination }) => combination);

/** Недопустимая запись `enum` (`EnumProp.isInvalid`): при сведении она отбрасывается, как в генераторе и превью. */
export const isInvalidEnumValue = (prop: PropUnion) => prop instanceof EnumProp && prop.isInvalid();

/** Источник базового значения или отдельного набора состояний. */
export type SelectedPropOrigin =
    | { kind: 'invariant' }
    | { kind: 'style'; variation: Variation; style: Style }
    | { kind: 'combination'; combination: Combination };

export interface SelectedProp {
    prop: PropUnion;
    from: SelectedPropOrigin;
    stateSources: Map<string, SelectedPropOrigin>;
}

export interface ResolveSelectedPropsOptions {
    /**
     * Накладывать инварианты первыми, под стилями и пересечениями (по умолчанию — да, как движок ядра и превью).
     * Инспектор берёт сведение без них: строка показывает значение источника, который можно править.
     */
    invariant?: boolean;
}

/**
 * Действующие значения при выбранных стилях — порядок движка ядра: инварианты, поверх них значения стилей в порядке
 * дерева (`variationOrder`, цветовая схема последней), поверх них — пересечения, все стили которых выбраны, от меньших
 * к большим и по ключу членов (`orderCombinations`). Более поздний источник с базовым значением
 * без своих состояний заменяет свойство целиком; иначе база и каждый набор состояний перекрываются независимо.
 * Недопустимое значение `enum` не учитывается.
 */
export const resolveSelectedProps = (
    config: Config,
    styleIDs: Iterable<string>,
    { invariant = true }: ResolveSelectedPropsOptions = {},
): Map<string, SelectedProp> => {
    const selected = new Set(styleIDs);
    const byID = new Map<string, SelectedProp>();
    const apply = (prop: PropUnion, from: SelectedPropOrigin) => {
        if (isInvalidEnumValue(prop)) return;
        const previous = byID.get(prop.getID());
        const hasBase = prop.getValue() !== undefined && prop.getValue() !== null;
        const fullOverride = hasBase && !prop.getStates()?.length;
        const stateSources = new Map(fullOverride ? [] : previous?.stateSources);
        for (const item of prop.getStates() ?? []) stateSources.set(stateKey(item.state), from);
        byID.set(prop.getID(), {
            prop: previous ? previous.prop.overlay(prop) : prop,
            from: !hasBase && previous ? previous.from : from,
            stateSources,
        });
    };
    if (invariant) {
        config
            .getInvariants()
            .getList()
            .forEach((prop) => apply(prop, { kind: 'invariant' }));
    }
    for (const variation of variationOrder(config)) {
        const style = variation.getStyles()?.find((item) => selected.has(item.getID()));
        style
            ?.getProps()
            ?.getList()
            .forEach((prop) => apply(prop, { kind: 'style', variation, style }));
    }
    const combinations = config.getCombinations();
    const matching = orderCombinations(
        config,
        combinations.filter(({ styleIDs: ids }) => ids.length > 0 && ids.every((id) => selected.has(id))),
    );
    // Native-вариация наследует самый длинный существующий префикс authoredId. Её родитель может
    // содержать другие значения служебных осей (xs + none + none), но задаёт базовую форму и размеры
    // для дочернего xs.required-start. Эти значения не копируются в сохранённые свойства пересечения.
    const ancestry = (id: string | undefined): Combination[] => {
        if (config.getPlatform() !== 'compose' || !id) return [];
        return combinations
            .filter((item) => item.authoredId && id.startsWith(`${item.authoredId}.`))
            .sort((a, b) => a.authoredId!.length - b.authoredId!.length);
    };
    const applied = new Set<Combination>();
    for (const combination of matching) {
        for (const inherited of [...ancestry(combination.authoredId), combination]) {
            if (applied.has(inherited)) continue;
            inherited.props.getList().forEach((prop) => apply(prop, { kind: 'combination', combination: inherited }));
            applied.add(inherited);
        }
    }
    return byID;
};
