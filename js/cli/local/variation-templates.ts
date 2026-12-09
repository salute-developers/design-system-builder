/**
 * Шаблоны web-параметров по значению вариации (`variationTemplates` записи `web-adapter.json`).
 *
 * Базовый шаблон держит в позициях `$n` значение свойства билдера, а прочие части — константой одного
 * значения вариации. Для остальных значений вариации константы берутся из конфига sdds-serv: если они
 * отличаются от базового шаблона, значению вариации нужен свой шаблон с теми же позициями `$n`.
 */

const NUMBER = /^-?(\d+\.?\d*|\.\d+)(rem|px)?$/;

/** Позиции частей сокращённой записи отступов в полной из четырёх частей, как её разворачивает CSS. */
const BOX_POSITIONS: Record<number, number[]> = { 1: [0, 0, 0, 0], 2: [0, 1, 0, 1], 3: [0, 1, 2, 1] };

/**
 * Части значения `raw` в форме шаблона из частей `base`: для шаблона из четырёх частей сокращённая запись отступов
 * разворачивается (`a b` → `a b a b`).
 */
const partsLike = (base: readonly string[], raw: string): string[] => {
    const parts = raw.trim().split(/\s+/);
    const positions = base.length === 4 ? BOX_POSITIONS[parts.length] : undefined;
    return positions?.map((index) => parts[index]) ?? parts;
};

/** Числа сравниваются в px с округлением до тысячных (`0.5rem` = `8px`, `-0` = `0`); прочее — строкой. */
const sameConstant = (left: string, right: string): boolean => {
    const a = NUMBER.exec(left);
    const b = NUMBER.exec(right);
    if (!a || !b) return left === right;
    const px = (match: RegExpExecArray) => {
        const value = parseFloat(match[0]) * (match[2] === 'rem' ? 16 : 1);
        return Math.round(value * 1000) / 1000 || 0;
    };
    return px(a) === px(b);
};

const PLACEHOLDER = /^\$\d+$/;

export interface PairValueTemplates {
    /** Значение вариации → шаблон; только значения, у которых константы отличаются от базового шаблона. */
    templates: Record<string, string>;
    /** Значения, для которых шаблон не построен: другая форма значения или разные значения на позициях `$n`. */
    problems: string[];
}

/**
 * Шаблоны по значению вариации для одной пары «свойство + ключ ядра».
 *
 * `base` — записанный базовый шаблон: его позиции `$n` не переопределяются. `values` — сырые значения
 * параметра ядра по значениям вариации из конфига sdds-serv. Значение другой формы (иное число частей
 * после разворота сокращённой записи, нечисло на позиции `$n`, разные числа на позициях одного `$n`)
 * попадает в `problems`, шаблон для него не строится.
 */
export const variationTemplatesFor = (base: string, values: ReadonlyMap<string, string>): PairValueTemplates => {
    const baseParts = base.trim().split(/\s+/);
    const templates: Record<string, string> = {};
    const problems: string[] = [];
    for (const [style, raw] of values) {
        const parts = partsLike(baseParts, raw);
        if (parts.length !== baseParts.length) {
            problems.push(`${style}: «${raw}» не ложится на шаблон «${base}»`);
            continue;
        }
        const byPlaceholder = new Map<string, string>();
        let shapeOk = true;
        for (const [index, part] of baseParts.entries()) {
            if (!PLACEHOLDER.test(part)) continue;
            const value = parts[index];
            const seen = byPlaceholder.get(part);
            if (!NUMBER.test(value) || (seen !== undefined && !sameConstant(seen, value))) {
                shapeOk = false;
                break;
            }
            byPlaceholder.set(part, value);
        }
        if (!shapeOk) {
            problems.push(`${style}: «${raw}» — на позициях подстановки шаблона «${base}» не одно число`);
            continue;
        }
        const differs = baseParts.some((part, index) => !PLACEHOLDER.test(part) && !sameConstant(part, parts[index]));
        if (!differs) continue;
        templates[style] = baseParts.map((part, index) => (PLACEHOLDER.test(part) ? part : parts[index])).join(' ');
    }
    return { templates, problems };
};

/**
 * Шаблон конфигурации для одного значения стиля: `selected` — шаблон, который выбран бы без записи конфигурации
 * (`default` с шаблонами по значению), `raw` — значение конфига sdds-serv этой конфигурации, `seed` — значение
 * свойства конфигурации в сидах (`41.008px`). Если подстановка `seed` в `selected` даёт `raw`, возвращается
 * `selected`. Иначе `$1` ставится на части `raw`, равные `seed`, остальные части — константы. Таких частей должно
 * быть столько же, сколько подстановок в `selected` (`$1 0 $1 0` — две): иначе позиция неоднозначна.
 */
export const configurationTemplateFor = (
    selected: string,
    raw: string,
    seed: string,
): { template?: string; problem?: string } => {
    const baseParts = selected.trim().split(/\s+/);
    const parts = partsLike(baseParts, raw);
    const reproduces =
        parts.length === baseParts.length &&
        baseParts.every((part, index) => sameConstant(PLACEHOLDER.test(part) ? seed : part, parts[index]));
    if (reproduces) return { template: selected };
    const positions = parts.flatMap((part, index) => (sameConstant(part, seed) ? [index] : []));
    const placeholders = baseParts.filter((part) => PLACEHOLDER.test(part)).length;
    if (positions.length === 0 || positions.length !== placeholders) {
        return {
            problem: positions.length
                ? `«${raw}»: значение сида ${seed} стоит в нескольких позициях`
                : `«${raw}»: значения сида ${seed} нет среди частей`,
        };
    }
    return { template: parts.map((part, index) => (positions.includes(index) ? '$1' : part)).join(' ') };
};
