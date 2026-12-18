/**
 * Нормализация стопов градиента до 0–1, повторяющая `NativeGradientNormalizer` из `frontend-kt` `feature-theme`.
 * Обе реализации проверяются общим файлом векторов
 * `frontend-kt/feature-theme/src/jvmTest/resources/native-gradient-normalization-vectors.json`.
 *
 * Хранимые стопы могут лежать за краем градиентной линии, как их даёт Figma, а нативная отрисовка и payload превью
 * принимают только 0–1. `linear` и `angular` обрезаются по краям с цветом исходного градиента на границе, у `radial`
 * радиус растягивается до дальнего стопа (на Android не больше 1, на iOS — пока конечный радиус не меньше 0). Углы
 * `angular` iOS вне −360…360 сдвигаются на целые обороты. Цвет на границе — смесь соседних стопов в sRGB с
 * предварительно умноженной прозрачностью, как в CSS.
 */

/** Стоп с позицией-долей: 0 — начало градиентной линии, 1 — конец. */
export interface FractionStop {
    color: string;
    position: number;
}

/** Слой градиента iOS или Android в форме хранения. */
export interface NormalizableLayer {
    kind?: unknown;
    [field: string]: unknown;
}

/** Раскрывает цвет стопа в HEX для смешивания; `null` — цвет не раскрыт. */
export type ColorResolver = (color: string) => string | null;

const asIs: ColorResolver = (color) => color;

/** Цвет как есть, если это HEX; ссылка на палитру без раскрытия — `null`. */
export const hexOnly: ColorResolver = (color) => (color.startsWith('#') ? color : null);

/** `#RRGGBBAA` цвета: HEX дополняется альфой, ссылка остаётся ссылкой. */
export const hex8 = (color: string) => {
    const long = color.replace(
        /^#([0-9a-f])([0-9a-f])([0-9a-f])([0-9a-f])?$/i,
        (_, r: string, g: string, b: string, a = 'F') => `#${r}${r}${g}${g}${b}${b}${a}${a}`,
    );
    return /^#[0-9a-f]{6}(?:[0-9a-f]{2})?$/i.test(long) ? `${long}FF`.slice(0, 9).toUpperCase() : color;
};

const round = (value: number) => Math.round(value * 1e6) / 1e6;
const inRange = (stop: FractionStop) => stop.position >= 0 && stop.position <= 1;

/** Каналы `[r, g, b, a]` HEX-цвета (`a` — доля 0–1) или `null`, если цвет не HEX. */
const rgba = (color: string | null) => {
    const full = hex8(String(color));
    if (!/^#[0-9A-F]{8}$/.test(full)) return null;
    const bytes = [1, 3, 5, 7].map((index) => parseInt(full.slice(index, index + 2), 16));
    return [bytes[0], bytes[1], bytes[2], bytes[3] / 255];
};

const hex = (value: number) =>
    Math.min(255, Math.max(0, Math.round(value)))
        .toString(16)
        .padStart(2, '0')
        .toUpperCase();

/** Смесь каналов [a] и [b] в доле [fraction] с предварительно умноженной прозрачностью, результат `#RRGGBBAA`. */
const mixPremultiplied = (a: number[], b: number[], fraction: number) => {
    const alpha = a[3] + (b[3] - a[3]) * fraction;
    const channels = [0, 1, 2].map((i) => (a[i] * a[3] + (b[i] * b[3] - a[i] * a[3]) * fraction) / (alpha || 1));
    return `#${[...channels, alpha * 255].map(hex).join('')}`;
};

/**
 * Цвет градиента из упорядоченных стопов в позиции [at] (доля); за крайними стопами — цвет крайнего стопа. Стоп в
 * этой позиции возвращается как записан (ссылка сохраняется), смесь соседей — `#RRGGBBAA` раскрытых через
 * [resolve] цветов; если цвет не раскрыт, берётся ближайший стоп.
 */
export const fractionColorAt = (stops: FractionStop[], at: number, resolve: ColorResolver = asIs): string => {
    // Первый стоп не левее точки: до первого стопа, за последним (-1) и в самой позиции стопа — цвет стопа.
    const next = stops.findIndex((stop) => stop.position >= at);
    if (next <= 0 || stops[next].position === at) return stops.slice(next)[0].color;
    const [left, right] = [stops[next - 1], stops[next]];
    const fraction = (at - left.position) / (right.position - left.position);
    const [from, to] = [rgba(resolve(left.color)), rgba(resolve(right.color))];
    if (!from || !to) return fraction <= 0.5 ? left.color : right.color;
    return mixPremultiplied(from, to, fraction);
};

/**
 * Стопы, обрезанные по 0–1 с цветом исходного градиента на границе. Стопы внутри 0–1 сохраняются как записаны;
 * если все стопы за одним краем, результат — два стопа в 0 и 1 с цветом ближайшего к видимой части стопа.
 */
export const clipStops = (stops: FractionStop[], resolve: ColorResolver = asIs): FractionStop[] => {
    // Цвет края берётся со стороны видимой части: в 0 — первый стоп в этой точке, в 1 — последний (по зеркальным
    // стопам). Стоп за краем встаёт на край с этим цветом; одинаковые соседние стопы схлопываются, а стопы внутри
    // 0–1 остаются как записаны.
    const mirrored = [...stops].reverse().map((stop) => ({ ...stop, position: -stop.position }));
    const edges = [fractionColorAt(stops, 0, resolve), fractionColorAt(mirrored, -1, resolve)];
    const clamped = stops.map((stop) => {
        const position = Math.min(1, Math.max(0, stop.position));
        return { color: position === stop.position ? stop.color : edges[position], position };
    });
    const previous = (i: number) => clamped[i - 1] ?? { color: '', position: Number.NaN };
    const result = clamped.filter(
        (stop, i) => stop.position !== previous(i).position || stop.color !== previous(i).color,
    );
    return result.length === 1 ? [0, 1].map((position) => ({ color: result[0].color, position })) : result;
};

/**
 * Стопы слоя (позиции — доли) или `null`, если `colors` и `locations` не одной длины, стопов меньше двух, позиции
 * не числа или убывают.
 */
export const fractionStopsOf = ({ locations, colors }: NormalizableLayer): FractionStop[] | null => {
    if (!Array.isArray(locations) || !Array.isArray(colors) || locations.length !== colors.length) return null;
    const stops = colors.map((color, i) => ({ color: String(color), position: locations[i] as number }));
    // Сравнение с отсутствующим предыдущим стопом ложно, поэтому первый стоп проходит.
    const ordered = stops.every(
        (stop, i) => Number.isFinite(stop.position) && !(stop.position < stops[i - 1]?.position),
    );
    return ordered && stops.length >= 2 ? stops : null;
};

/**
 * Поля радиуса слоя `radial` после растяжения до дальнего стопа [farthest] и делитель позиций. У iOS
 * (`startRadius`/`endRadius`) конечный радиус растягивается полностью, у Android (`radius`) — не больше 1: генератор
 * plasma-android принимает радиус только от 0 до 1, а то, что за ним, обрезается. Слой без радиуса не меняется.
 */
const scaleRadial = (layer: NormalizableLayer, farthest: number): [NormalizableLayer, number] => {
    const { startRadius, endRadius, radius } = layer as Record<string, number>;
    const reach = Math.max(farthest, 1);
    // Сужающийся радиус iOS (start > end) растёт не дальше нуля: предел делителя — start / (start − end).
    const shrink = startRadius / (startRadius - endRadius);
    const iosDivisor = Math.min(reach, ...[shrink].filter((limit) => limit > 0));
    if (typeof endRadius === 'number')
        return [{ endRadius: round(startRadius + iosDivisor * (endRadius - startRadius)) }, iosDivisor];
    // Делитель позиций — min(max(farthest, 1), 1 / radius): радиус растёт до дальнего стопа, но не больше 1.
    const divisor = Math.min(reach, ...[1 / radius].filter((limit) => limit > 0));
    return Number.isFinite(radius) ? [{ radius: round(radius * divisor) }, divisor] : [{}, 1];
};

const TURN = 360;
/** Поля углов слоя: `startAngle` и `endAngle` у `angular` iOS, `angle` у `linear`. */
const ANGLE_FIELDS = ['startAngle', 'endAngle', 'angle'];
/** Поля углов, которые есть у слоя числом: поле `null` или не число не сдвигается, как в нормализаторе Kotlin. */
const angleFields = (layer: NormalizableLayer) => ANGLE_FIELDS.filter((field) => typeof layer[field] === 'number');

/**
 * Сдвиг углов слоя на целые обороты, после которого все они в −360…360 (генераторы plasma-ios и plasma-android
 * принимают только их); 0 — сдвиг не нужен, у слоя нет углов или дуга в диапазон не помещается.
 */
export const angleShift = (layer: NormalizableLayer): number => {
    const angles = angleFields(layer).map((field) => layer[field] as number);
    // У слоя без углов min и max бесконечны, оборотов 0, и сдвиг 0.
    const [low, high] = [Math.min(...angles), Math.max(...angles)];
    const turns = (overflow: number) => Math.ceil(Math.max(overflow, 0) / TURN) * TURN;
    const shift = turns(-TURN - low) - turns(high - TURN);
    return low + shift >= -TURN && high + shift <= TURN ? shift : 0;
};

/**
 * Слой iOS или Android со стопами 0–1 (и радиусом Android не больше 1). Слой без выхода за 0–1, слой `color` и слой неизвестной формы
 * возвращаются без изменений; платформа радиального слоя определяется по его полям.
 */
export const normalizeNativeLayer = <T extends NormalizableLayer>(layer: T): T => {
    // Слой `color` и слой без стопов не меняются: у них нет `locations`.
    const stops = fractionStopsOf(layer);
    // Радиус Android больше 1 генератор plasma-android не принимает: он приводится тем же растяжением. Поле
    // `radius` есть только у `radial` Android.
    const oversized = Number((layer as Record<string, unknown>).radius) > 1;
    // У слоя без углов сдвиг 0: сравнения с NaN ложны.
    const shift = angleShift(layer);
    if (!stops || (!oversized && !shift && stops.every(inRange))) return layer;
    // Без сдвига углы остаются как записаны.
    const angles = Object.fromEntries(
        angleFields(layer)
            .filter(() => shift !== 0)
            .map((field) => [field, round(Number(layer[field]) + shift)]),
    );
    const farthest = stops[stops.length - 1].position;
    // Растяжение до max(farthest, 1): у слоя без дальнего стопа и большого радиуса делитель 1.
    const [radius, divisor] = layer.kind === 'radial' ? scaleRadial(layer, farthest) : [{}, 1];
    const clipped = clipStops(stops.map((stop) => ({ ...stop, position: stop.position / divisor })));
    return {
        ...layer,
        ...radius,
        ...angles,
        colors: clipped.map((stop) => stop.color),
        locations: clipped.map((stop) => round(stop.position)),
    };
};
