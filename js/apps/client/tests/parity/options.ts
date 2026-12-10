import { pilotComponents } from './components.ts';

/** Параметры прогона сравнения; читаются из переменных окружения, которые выставляет `scripts/parity.mjs`. */
export type ParityOptions = Readonly<{
    storybookUrl: string;
    clientUrl: string;
    gatewayUrl: string;
    username: string;
    password: string;
    /** Имя дизайн-системы в билдере. */
    designSystem: string;
    /** Проект — только при совпадении имён дизайн-систем. */
    projectId?: string;
    /** Исходники plasma: версия ядра Storybook и карта переменных ядра. */
    plasmaDir?: string;
    components: readonly string[];
    themes: readonly ('light' | 'dark')[];
    full: boolean;
    /** Доля разных пикселей, при которой точка считается расхождением по снимку. */
    pixelThreshold: number;
    outDir: string;
}>;

const trimmed = (value: string | undefined) => (value?.trim() ? value.trim() : undefined);

function url(value: string, name: string): string {
    try {
        const parsed = new URL(value);
        if (!parsed.pathname.endsWith('/')) parsed.pathname += '/';
        return parsed.href;
    } catch {
        throw new Error(`${name}: некорректный адрес «${value}»`);
    }
}

/** Читает параметры прогона; неверные значения — ошибка до запуска браузера. */
export function readParityOptions(env: NodeJS.ProcessEnv = process.env): ParityOptions {
    const themes = (trimmed(env.PARITY_THEMES) ?? 'light,dark').split(',').map((theme) => theme.trim());
    for (const theme of themes) {
        if (theme !== 'light' && theme !== 'dark') throw new Error(`PARITY_THEMES: неизвестная тема «${theme}»`);
    }
    const threshold = Number(trimmed(env.PARITY_PIXEL_THRESHOLD) ?? '0.002');
    if (!Number.isFinite(threshold) || threshold < 0 || threshold > 1) {
        throw new Error('PARITY_PIXEL_THRESHOLD: ожидается доля от 0 до 1');
    }
    const components = trimmed(env.PARITY_COMPONENTS)
        ?.split(',')
        .map((name) => name.trim())
        .filter(Boolean);
    const outDir = trimmed(env.PARITY_OUT_DIR);
    if (!outDir) throw new Error('PARITY_OUT_DIR не задан: запускайте через npm run parity');
    return {
        storybookUrl: url(trimmed(env.PARITY_STORYBOOK_URL) ?? 'http://localhost:7012/', 'PARITY_STORYBOOK_URL'),
        clientUrl: url(trimmed(env.PARITY_CLIENT_URL) ?? 'http://localhost:3002/', 'PARITY_CLIENT_URL'),
        gatewayUrl: url(trimmed(env.PARITY_GATEWAY_URL) ?? 'http://localhost:8080/', 'PARITY_GATEWAY_URL'),
        username: trimmed(env.PARITY_USERNAME) ?? 'admin@example.com',
        password: env.PARITY_PASSWORD ?? 'password',
        designSystem: trimmed(env.PARITY_DESIGN_SYSTEM) ?? 'base',
        projectId: trimmed(env.PARITY_PROJECT_ID),
        plasmaDir: trimmed(env.PARITY_PLASMA_DIR),
        components: components?.length ? components : pilotComponents,
        themes: themes as ('light' | 'dark')[],
        full: env.PARITY_FULL === 'true',
        pixelThreshold: threshold,
        outDir,
    };
}
