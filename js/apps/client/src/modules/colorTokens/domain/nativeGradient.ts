import {
    GRADIENT_DEFAULTS,
    STOP_POSITION_LIMIT,
    hex8,
    isColorString,
    parseWebLayer,
    webLayers,
    type GradientModel,
    type GradientStopModel,
    type StopColorResolver,
} from './gradient';
import { clipStops, fractionColorAt, fractionStopsOf, hexOnly } from './nativeGradientNormalization';

export type NativePlatform = 'ios' | 'android';
export const NATIVE_PLATFORMS: readonly NativePlatform[] = ['ios', 'android'];

/** Слой значения iOS или Android: `linear`, `radial`, `angular` или `color`. */
export interface NativeLayer {
    kind: string;
    [field: string]: unknown;
}

/**
 * Отсчёт угла Conic у SwiftUI и Android (`SweepGradient`) — вправо, у CSS — вверх: угол CSS `A` на iOS и Android —
 * `A − 90`.
 */
export const NATIVE_CONIC_OFFSET = 90;

/**
 * Стопы Android для Conic с начальным углом CSS [from]: в слое `angular` угла нет, а Android начинает градиент справа,
 * поэтому стопы сдвигаются по кругу на `s = (from − 90) / 360` по модулю 1, а на шов в позиции 0 и 1 ставится цвет
 * градиента в точке `1 − s`. Сдвиг по кругу
 * определён только для оборота 0–360°, поэтому стопы за пределами 0–100 сначала обрезаются по краям с цветом
 * градиента на границе — для конического градиента это точное преобразование. Крайние цвета продлеваются стопами в
 * 0 и 100, как в CSS: иначе после сдвига на месте шва исходного градиента цвета смешались бы, а не сменились резко.
 */
export const rotatedConicStops = (
    stops: GradientStopModel[],
    from: number,
    resolve: StopColorResolver = hexOnly,
): GradientStopModel[] => {
    const start = from - NATIVE_CONIC_OFFSET;
    const shift = (((start % 360) + 360) % 360) / 360;
    const sorted = [...stops].sort((a, b) => a.position - b.position);
    const ordered = clipStops(
        sorted.map((stop) => ({ color: stop.color, position: stop.position / 100 })),
        resolve,
    ).map((stop) => ({ color: stop.color, position: Number((stop.position * 100).toFixed(6)) }));
    if (shift === 0) return ordered;
    const [first, last] = [ordered[0], ordered[ordered.length - 1]];
    // Стоп в 0 нужен, только если первый стоп правее 0, стоп в 100 — если последний левее 100.
    const padded = [
        ...[{ color: first.color, position: 0 }].filter(() => first.position > 0),
        ...ordered,
        ...[{ color: last.color, position: 100 }].filter(() => last.position < 100),
    ];
    const moved = padded.map((stop) => {
        const position = stop.position / 100 + shift;
        return { color: stop.color, position: position >= 1 ? position - 1 : position, wrapped: position >= 1 };
    });
    // Перенесённые за шов стопы идут первыми: так порядок не нарушается и резкий переход в точке `from` сохраняется.
    const around = [...moved.filter((stop) => stop.wrapped), ...moved.filter((stop) => !stop.wrapped)];
    const seam = fractionColorAt(
        ordered.map((stop) => ({ color: stop.color, position: stop.position / 100 })),
        1 - shift,
        resolve,
    );
    return [
        { color: seam, position: 0 },
        ...around.map((stop) => ({ color: stop.color, position: Number((stop.position * 100).toFixed(6)) })),
        { color: seam, position: 100 },
    ];
};

/**
 * Слой платформы из модели. Conic на Android — без угла: с [rotate] стопы сдвигаются на начальный угол, без него
 * (своё значение платформы) остаются как есть.
 */
export const formatNativeLayer = (
    model: GradientModel,
    platform: NativePlatform,
    rotate = false,
    resolve?: StopColorResolver,
): NativeLayer => {
    const androidConic = model.type === 'conic' && platform === 'android';
    const stops = [...(androidConic && rotate ? rotatedConicStops(model.stops, model.from, resolve) : model.stops)];
    stops.sort((a, b) => a.position - b.position);
    const fields = {
        locations: stops.map((stop) => Number((stop.position / 100).toFixed(6))),
        colors: stops.map((stop) => hex8(stop.color)),
    };
    if (model.type === 'linear') return { kind: 'linear', ...fields, angle: model.angle };
    // В форматах iOS и Android Radial только круговой: эллипс передаётся кругом большего радиуса (приближение).
    const [centerX, centerY, radius] = [model.centerX, model.centerY, Math.max(model.radius, model.radiusY)].map(
        (value) => Number((value / 100).toFixed(6)),
    );
    if (model.type === 'radial')
        return platform === 'ios'
            ? { kind: 'radial', ...fields, centerX, centerY, startRadius: 0, endRadius: radius }
            : { kind: 'radial', ...fields, centerX, centerY, radius };
    if (androidConic) return { kind: 'angular', ...fields, centerX, centerY };
    // Угол CSS `A` на iOS — `A − 90`. Генератор plasma-ios принимает углы только от −360 до 360: начальный угол
    // приводится к (−360, 0], оборот — к нему + 360 (from 0 → −90…270, 90 → 0…360, 180 → −270…90).
    const native = model.from - NATIVE_CONIC_OFFSET;
    const startAngle = native - 360 * Math.ceil(native / 360);
    return { kind: 'angular', ...fields, startAngle, endAngle: startAngle + 360, centerX, centerY };
};

/**
 * Значение iOS или Android, построенное из web-значения (слои или строка): цвет — тот же цвет или ссылка (строка), градиент — массив слоёв
 * формата платформы, слой-цвет — `{ kind: "color", background }`. [resolve] раскрывает ссылки для цвета шва Conic.
 */
export const deriveNative = (
    value: unknown,
    platform: NativePlatform,
    resolve?: StopColorResolver,
): NativeLayer[] | string => {
    const web = webLayers(value);
    if (web.length === 1 && isColorString(web[0])) return web[0];
    return web.map((layer) => {
        const model = parseWebLayer(layer);
        if (model) return formatNativeLayer(model, platform, true, resolve);
        return { kind: 'color', background: isColorString(layer) ? hex8(layer) : layer };
    });
};

/**
 * Поля геометрии слоя платформы по виду и платформе: поле слоя → поле модели (`null` — поле обязательно, но в модель
 * не попадает). У Conic Android начального угла нет: модель получает 0°.
 */
const NATIVE_GEOMETRY: Record<
    string,
    { type: GradientModel['type']; fields: Record<string, keyof GradientModel | null> }
> = {
    'linear:ios': { type: 'linear', fields: { angle: 'angle' } },
    'linear:android': { type: 'linear', fields: { angle: 'angle' } },
    'radial:ios': {
        type: 'radial',
        fields: { centerX: 'centerX', centerY: 'centerY', startRadius: null, endRadius: 'radius' },
    },
    'radial:android': { type: 'radial', fields: { centerX: 'centerX', centerY: 'centerY', radius: 'radius' } },
    'angular:ios': {
        type: 'conic',
        fields: { centerX: 'centerX', centerY: 'centerY', startAngle: 'from', endAngle: null },
    },
    'angular:android': { type: 'conic', fields: { centerX: 'centerX', centerY: 'centerY' } },
};
/** Поля модели в процентах: в слое платформы они хранятся долями 0–1. */
const PERCENT_FIELDS = new Set<string>(['centerX', 'centerY', 'radius']);

/**
 * Стопы слоя платформы: `locations` и `colors` одной длины, не меньше двух, позиции от −10 до 10 (стоп за краем
 * хранится как есть) не убывают.
 */
const nativeStops = (layer: NativeLayer): GradientStopModel[] | null => {
    const stops = fractionStopsOf(layer)?.map((stop) => ({
        ...stop,
        position: Number((stop.position * 100).toFixed(6)),
    }));
    const valid = stops?.every((stop) => isColorString(stop.color) && Math.abs(stop.position) <= STOP_POSITION_LIMIT);
    return valid ? stops! : null;
};

/** Модель слоя платформы или `null`, если слой не градиент или в нём нет полей своего вида. */
export const parseNativeLayer = (layer: NativeLayer, platform: NativePlatform): GradientModel | null => {
    const geometry = NATIVE_GEOMETRY[`${layer?.kind}:${platform}`];
    const stops = geometry ? nativeStops(layer) : null;
    const fields = Object.entries(geometry?.fields ?? {});
    if (!stops || fields.some(([field]) => typeof layer[field] !== 'number')) return null;
    const values = fields.flatMap(([field, target]) => {
        const value = layer[field] as number;
        return target ? [[target, PERCENT_FIELDS.has(target) ? Number((value * 100).toFixed(6)) : value]] : [];
    });
    const model: GradientModel = { ...GRADIENT_DEFAULTS, ...Object.fromEntries(values), type: geometry.type, stops };
    // Radial платформы — круг: вертикальный радиус равен горизонтальному. Начальный угол iOS `S` — угол CSS `S + 90`,
    // приведённый к 0–360° (−270 → 180); у Android угла нет, его Conic начинается справа — угол CSS 90°.
    const from = model.from + Number(geometry.type === 'conic') * NATIVE_CONIC_OFFSET;
    return { ...model, radiusY: model.radius, from: ((from % 360) + 360) % 360 };
};

/** Цвет сплошного значения платформы: строка, массив из одной строки или один слой `color`; иначе `null`. */
export const nativeSolidColor = (value: unknown): string | null => {
    const single = Array.isArray(value) && value.length === 1 ? value[0] : value;
    const layer = single as NativeLayer | null | undefined;
    const color = typeof single === 'string' ? single.trim() : layer?.kind === 'color' ? layer.background : null;
    return typeof color === 'string' && isColorString(color) ? color : null;
};
