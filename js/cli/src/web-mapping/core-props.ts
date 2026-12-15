/**
 * Допустимость вариации по пропу корня ядра с тем же именем. Имя вариации в веб-пакете — проп компонента ядра, имя
 * стиля — значение этого пропа, поэтому вариация не должна отдавать ядру значение, которого оно не ждёт.
 */
import { runtimeKeysOf, type ApiMetaComponent } from './api-meta.ts';

/**
 * Вид пропа корня ядра: `string` — проп вариации (соглашение ядра), `literals` — перечисление строковых литералов,
 * `boolean` — булев, `other` — всё остальное, включая пропсы, объявленные не в ядре (атрибуты HTML).
 */
export type CorePropKind = 'string' | 'literals' | 'boolean' | 'other';

export interface CoreProp {
    name: string;
    kind: CorePropKind;
    /** Только у `literals`: значения без дублей в порядке объявления. */
    values?: string[];
}

export interface VariationCheckInput {
    name: string;
    /** Имена стилей вариации; у флаговой — `['true']`. */
    styles: string[];
}

export type VariationProblem =
    /** Имя занято пропом, который не принимает строку стиля. */
    | { kind: 'reserved'; coreProp: string }
    /** Булев проп под нефлаговой вариацией. */
    | { kind: 'boolean'; coreProp: string }
    /** Стили вне перечисления пропа. */
    | { kind: 'values'; coreProp: string; styles: string[]; allowed: string[] };

/** Имя стиля флаговой вариации. */
export const FLAG_STYLE_NAME = 'true';

const isFlag = (styles: string[]) => styles.length === 1 && styles[0] === FLAG_STYLE_NAME;

/**
 * Нарушение вариации по пропу корня ядра или `undefined`. Без описания пропсов (`coreProps`) проверки нет; имя, не
 * совпадающее с пропом, и ключ `runtimeProps` допускают любые стили.
 */
export function variationCoreProblem(
    component: ApiMetaComponent | undefined,
    variation: VariationCheckInput,
): VariationProblem | undefined {
    const prop = component?.coreProps?.find((candidate) => candidate.name === variation.name);
    if (!prop) return undefined;
    if (runtimeKeysOf(component).some((key) => key.name === variation.name)) return undefined;

    switch (prop.kind) {
        case 'string':
            return undefined;
        case 'literals': {
            const allowed = prop.values ?? [];
            const outside = variation.styles.filter((style) => !allowed.includes(style));
            return outside.length > 0 ? { kind: 'values', coreProp: prop.name, styles: outside, allowed } : undefined;
        }
        case 'boolean':
            return variation.styles.length === 0 || isFlag(variation.styles)
                ? undefined
                : { kind: 'boolean', coreProp: prop.name };
        default:
            return { kind: 'reserved', coreProp: prop.name };
    }
}

/** Причина нарушения одной строкой для сообщений генератора и импорта. */
export const describeVariationProblem = (problem: VariationProblem): string => {
    switch (problem.kind) {
        case 'values':
            return `styles ${problem.styles.join(', ')} are not values of the core prop (${problem.allowed.join(', ')})`;
        case 'boolean':
            return 'the core prop is boolean, only a flag variation (single style "true") fits';
        default:
            return 'the core prop does not accept a style name';
    }
};
