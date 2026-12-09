import type { PointComparison } from './compare.ts';
import type { OverlayResult } from './overlay.ts';
import type { Finding, MatrixPoint } from './types.ts';

/** Статус точки, шага сценария или слоя. */
export type PointStatus = 'match' | 'diff' | 'theme' | 'theme-pixels' | 'error';

/**
 * Результат точки в одной теме; снимки — относительные пути внутри каталога отчёта. `comparison` и `images` —
 * поле (корень компонента), `overlay` — слой компонента со слоем; `status` — худший из статусов поля и слоя.
 */
export type PointResult = Readonly<{
    point: MatrixPoint;
    theme: 'light' | 'dark';
    status: PointStatus;
    error?: string;
    comparison?: Omit<PointComparison, 'diffPng'>;
    images?: Readonly<{ storybook: string; builder: string; diff?: string }>;
    overlay?: OverlayResult;
}>;

/** Шаг сценария поведения. */
export type ScenarioResult = Readonly<{
    theme: 'light' | 'dark';
    step: string;
    status: PointStatus;
    error?: string;
    aria?: Readonly<{ storybook: string; builder: string }>;
    comparison?: Omit<PointComparison, 'diffPng'>;
    images?: Readonly<{ storybook: string; builder: string; diff?: string }>;
}>;

/** Расхождение переменной темы или фона. */
export type ThemeDiff = Readonly<{ theme: 'light' | 'dark'; name: string; storybook: string; builder: string }>;

/** Результат пары историй. */
export type PairResult = Readonly<{
    storybook: string;
    plugin: string;
    points: readonly PointResult[];
    scenarios: readonly ScenarioResult[];
}>;

/** Результат компонента, пишется воркером в `components/<имя>.json`. */
export type ComponentResult = Readonly<{
    component: string;
    status: 'compared' | 'unmatched' | 'error';
    error?: string;
    durationMs: number;
    findings: readonly Finding[];
    pairs: readonly PairResult[];
    themeDiffs: readonly ThemeDiff[];
    pluginCoreVersion?: string;
    pluginBuild?: string;
}>;

/** Сведения о прогоне, которые пишет глобальная подготовка. */
export type RunInfo = Readonly<{
    startedAt: string;
    designSystem: Readonly<{ projectId: string; designSystemId: string; tenantId: string; name: string }>;
    journalBefore: Readonly<{ total: string | null; first: string | null }>;
    storybookUrl: string;
    storybookCoreVersion: string;
    components: readonly string[];
    themes: readonly ('light' | 'dark')[];
    full: boolean;
    pixelThreshold: number;
}>;
