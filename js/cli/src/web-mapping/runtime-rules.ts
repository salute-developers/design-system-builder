/**
 * Правила рантайм-пропсов ядра и общий порядок перекрытия значений (более поздний перекрывает ранний): инвариант,
 * затем вариации в порядке дерева «Структуры» (порядок модели, вариация с ролью цветовой схемы последней), затем
 * пересечения по числу членов и ключу членов. Так же применяет значения движок ядра, поэтому в этом порядке генератор
 * пишет и разделы конфига, и ключи `variations`, и элементы `intersections`, и правила; `resolveRuntimeProps` ядра
 * применяет правила по порядку.
 */

/** Условие правила: вариация → имя стиля, у флаговой вариации — `true`. */
export type RuntimeWhen = Record<string, string | boolean>;

/** Правило рантайм-пропсов: при сочетании `when` ключи `props` получают свои значения. По форме — `RuntimeRule` ядра. */
export interface RuntimeRuleData {
    when: RuntimeWhen;
    props: Record<string, string>;
}

/** Значения `enum` одного источника конфигурации по ключам `runtimeProps` ядра. */
export interface RuntimeSource {
    kind: 'variation' | 'combination' | 'invariant';
    /** Стиль вариации (один член) или члены пересечения; у инварианта пусто. */
    when: RuntimeWhen;
    values: Record<string, string>;
}

/** Ключ `runtimeProps` ядра: допустимые значения и значение по умолчанию из API-меты. */
export interface RuntimeKeySpec {
    values: string[];
    default: string;
}

/** Сравнение строк посимвольно по кодовым единицам UTF-16, без `localeCompare`: результат не зависит от локали. */
const compareCodeUnits = (left: string, right: string) => (left < right ? -1 : left > right ? 1 : 0);

/**
 * Ключ членов пересечения: строки `<имя вариации>=<имя стиля>`, отсортированные по кодовым единицам и соединённые
 * через `|` (`{ size: 'xs', labelPlacement: 'outer' }` → `labelPlacement=outer|size=xs`).
 */
export const combinationMembersKey = (members: RuntimeWhen): string =>
    Object.entries(members)
        .map(([variation, style]) => `${variation}=${String(style)}`)
        .sort(compareCodeUnits)
        .join('|');

/** Порядок пересечений: по возрастанию числа членов, при равенстве — по ключу членов. */
export const compareCombinations = (left: RuntimeWhen, right: RuntimeWhen): number =>
    Object.keys(left).length - Object.keys(right).length ||
    compareCodeUnits(combinationMembersKey(left), combinationMembersKey(right));

/** Имя вариации цветовой схемы без роли у всех вариаций конфигурации. */
export const COLOR_SCHEME_FALLBACK_NAME = 'view';

/**
 * Вариация цветовой схемы: вариация с ролью (`bindings[].type = 'view'` native-конфигурации), а если роли нет ни у
 * одной — вариация с именем `view`; без обеих — нет.
 */
export const colorSchemeVariationName = (
    variations: ReadonlyArray<{ name: string; colorScheme: boolean }>,
): string | undefined =>
    variations.find((variation) => variation.colorScheme)?.name ??
    variations.find((variation) => variation.name === COLOR_SCHEME_FALLBACK_NAME)?.name;

/** Вариации в порядке дерева: порядок модели, вариация с ролью цветовой схемы последней. */
export const variationTreeOrder = <T>(variations: readonly T[], isColorScheme: (variation: T) => boolean): T[] => [
    ...variations.filter((variation) => !isColorScheme(variation)),
    ...variations.filter((variation) => isColorScheme(variation)),
];

/**
 * Правила рантайм-пропсов в общем порядке перекрытия: правило инварианта (`when: {}`) первым, затем правила вариаций в
 * порядке `variationOrder` и правила пересечений по числу членов и ключу членов. Значение ключа, которого нет в `keys`, или
 * значение вне списка ключа в правила не попадает и возвращается в `skipped`; источник без допустимых значений правила
 * не даёт. Члены `when` выводятся в порядке `variationOrder`.
 */
export function buildRuntimeRules(
    sources: RuntimeSource[],
    variationOrder: string[],
    keys: Record<string, RuntimeKeySpec>,
): { rules: RuntimeRuleData[]; skipped: Array<{ property: string; value: string }> } {
    const position = (variation: string) => {
        const index = variationOrder.indexOf(variation);
        return index === -1 ? variationOrder.length : index;
    };
    const ordered = (when: RuntimeWhen): RuntimeWhen =>
        Object.fromEntries(Object.entries(when).sort(([left], [right]) => position(left) - position(right)));
    const variationRank = (source: RuntimeSource) => position(Object.keys(source.when)[0] ?? '');

    const variations = sources
        .filter((source) => source.kind === 'variation')
        .sort((left, right) => variationRank(left) - variationRank(right));
    const combinations = sources
        .filter((source) => source.kind === 'combination')
        .sort((left, right) => compareCombinations(left.when, right.when));
    const invariants = sources.filter((source) => source.kind === 'invariant');

    const rules: RuntimeRuleData[] = [];
    const skipped: Array<{ property: string; value: string }> = [];
    for (const source of [...invariants, ...variations, ...combinations]) {
        const props: Record<string, string> = {};
        for (const [property, value] of Object.entries(source.values)) {
            if (!Object.hasOwn(keys, property) || !keys[property].values.includes(value)) {
                skipped.push({ property, value });
                continue;
            }
            props[property] = value;
        }
        if (Object.keys(props).length === 0) continue;
        rules.push({ when: source.kind === 'invariant' ? {} : ordered(source.when), props });
    }

    return { rules, skipped };
}
