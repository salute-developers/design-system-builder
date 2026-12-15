import type { PointComparison } from './compare.ts';
import type { PointStatus } from './results.ts';

/** Прямоугольник в координатах страницы. */
export type Box = Readonly<{ x: number; y: number; width: number; height: number }>;

/** Сторона сравнения. */
export type Side = 'storybook' | 'builder';

/** Название стороны в тексте отчёта. */
export const SIDE_NAMES: Readonly<Record<Side, string>> = { storybook: 'Storybook', builder: 'билдер' };

/** Результат слоя (`overlay`) в точке; снимки — относительные пути внутри каталога отчёта. */
export type OverlayResult = Readonly<{
    status: PointStatus;
    error?: string;
    /** Слой выходит за видимую область стороны: снимок обрезан. */
    cropped?: Readonly<Partial<Record<Side, boolean>>>;
    comparison?: Omit<PointComparison, 'diffPng'>;
    images?: Readonly<{ storybook: string; builder: string; diff?: string }>;
}>;

/** Пересечение прямоугольников; `undefined`, если они не пересекаются. */
export function intersect(left: Box, right: Box): Box | undefined {
    const x = Math.max(left.x, right.x);
    const y = Math.max(left.y, right.y);
    const width = Math.min(left.x + left.width, right.x + right.width) - x;
    const height = Math.min(left.y + left.height, right.y + right.height) - y;
    return width > 0 && height > 0 ? { x, y, width, height } : undefined;
}

/**
 * Область снимка: прямоугольник элемента с запасом `margin`, ограниченный видимой областью, в целых пикселях.
 * `cropped` — сам элемент (без запаса) не помещается в видимую область.
 */
export function clipArea(box: Box, visible: Box, margin = 4): { clip: Box; cropped: boolean } | undefined {
    const padded = {
        x: Math.floor(box.x) - margin,
        y: Math.floor(box.y) - margin,
        width: Math.ceil(box.width) + 2 * margin,
        height: Math.ceil(box.height) + 2 * margin,
    };
    const area = intersect(padded, visible);
    if (!area) return undefined;
    const x = Math.ceil(area.x);
    const y = Math.ceil(area.y);
    const clip = {
        x,
        y,
        width: Math.floor(area.x + area.width) - x,
        height: Math.floor(area.y + area.height) - y,
    };
    const cropped =
        box.x < visible.x - 0.5 ||
        box.y < visible.y - 0.5 ||
        box.x + box.width > visible.x + visible.width + 0.5 ||
        box.y + box.height > visible.y + visible.height + 0.5;
    return clip.width > 0 && clip.height > 0 ? { clip, cropped } : undefined;
}

/** Текст ошибки «слой не открыт» со сторонами, где корень слоя не найден; `undefined`, если открыт на обеих. */
export function overlayMissing(found: Readonly<Record<Side, boolean>>): string | undefined {
    const missing = (['storybook', 'builder'] as const).filter((side) => !found[side]).map((side) => SIDE_NAMES[side]);
    return missing.length ? `Слой не открыт: ${missing.join(' и ')}` : undefined;
}

/** Результат слоя по сравнению снимков обеих сторон. */
export function overlayResult(
    comparison: Omit<PointComparison, 'diffPng'>,
    cropped: Readonly<Record<Side, boolean>>,
    images?: OverlayResult['images'],
): OverlayResult {
    const flags = Object.fromEntries((['storybook', 'builder'] as const).filter((side) => cropped[side]).map((side) => [side, true]));
    return {
        status: comparison.status,
        comparison,
        ...(Object.keys(flags).length ? { cropped: flags } : {}),
        ...(images ? { images } : {}),
    };
}

const SEVERITY: readonly PointStatus[] = ['match', 'theme', 'theme-pixels', 'diff', 'error'];

/** Итог точки по полю и слою: худший из статусов (ошибка > расхождение > тема и пиксели > только тема > совпадение). */
export function combineStatus(field: PointStatus, overlay?: OverlayResult): PointStatus {
    if (!overlay) return field;
    return SEVERITY.indexOf(overlay.status) > SEVERITY.indexOf(field) ? overlay.status : field;
}
