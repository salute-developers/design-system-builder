import type { ThemePreview } from '../../themes/domain/theme';

export interface DesignSystem {
    id: string;
    projectId: string | null;
    isTechnical?: boolean;
    name: string;
    visibility?: 'private' | 'public';
    projectName?: string;
    description?: string | null;
    tenantCount: number;
    themePreviews: Array<{ tenantId: string; name: string; preview: ThemePreview }>;
    draftId?: string | null;
    draftRevision?: number | null;
}

/** Определение токена в файле темы: у цвета и градиента имя начинается с режима `light.`/`dark.`. */
export interface ThemeFileToken {
    type: string;
    name: string;
    displayName?: string | null;
    description?: string | null;
    enabled?: boolean;
}

/** Файл темы в формате импорта и экспорта: `meta` и значения `variations[тип][платформа][имя]`. */
export interface ThemeFile {
    meta: { name: string; version?: string | null; tokens: ThemeFileToken[] };
    variations: Record<string, Record<string, Record<string, unknown>>>;
}

export interface ImportedDesignSystem {
    designSystemId: string;
    tenantId: string;
    name: string;
}

export interface DesignSystemTokenDefinition {
    id: string;
    name: string;
    type: string;
}

export const formatThemeCount = (count: number) => {
    const lastTwo = count % 100;
    const last = count % 10;
    const noun =
        last === 1 && lastTwo !== 11
            ? 'тема'
            : last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14)
              ? 'темы'
              : 'тем';
    return `${count} ${noun}`;
};

/** Данные команды создания. Выбор релиза допустим в настроенном канале проекта. */
export type SeedPlatform = 'compose' | 'web';

export interface CreateDesignSystemInput {
    seedPlatforms?: SeedPlatform[];
    name: string;
    projectName: string;
    description?: string;
    composeCoreReleaseId?: string;
}

/** Релиз, на котором сервер проверил стартовые стили. */
export interface ComposeCoreOption {
    id: string;
    version: string;
}

/** Отсутствие совпадений окончательно только при завершённом обходе каталога. */
export interface ComposeCoreOptionsPage {
    channel: string;
    releases: ComposeCoreOption[];
    nextCursor?: string | null;
}

/** Коды, для которых создание ДС или проверка каталога допускают предметное восстановление. */
export type DesignSystemCreationErrorCode =
    | 'COMPOSE_SEED_NO_COMPATIBLE_CORE'
    | 'COMPOSE_SEED_PROBE_BUSY'
    | 'COMPOSE_SEED_CORE_INCOMPATIBLE'
    | 'COMPOSE_SEED_RELEASE_UNAVAILABLE'
    | 'COMPOSE_SEED_INVALID'
    | 'COMPOSE_SEED_CORE_UNAVAILABLE'
    | 'INVALID_COMPOSE_RELEASE'
    | 'INVALID_CORE_CURSOR'
    | 'constraint_conflict'
    | 'IDEMPOTENCY_KEY_REUSED';
