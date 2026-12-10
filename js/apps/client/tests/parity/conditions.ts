import type { ArgCondition, ArgValue, PointArgs, StoryArgType } from './types.ts';

const isEqual = (left: unknown, right: unknown) => JSON.stringify(left) === JSON.stringify(right);

/**
 * Включён ли аргумент при данных аргументах и глобальных параметрах — как `includeConditionalArg` Storybook:
 * источник — ровно один из `arg` и `global`, проверка — ровно одна из `truthy` (по умолчанию `true`), `eq`, `neq`,
 * `exists`.
 */
export function includeArg(condition: ArgCondition | undefined, args: PointArgs, globals: PointArgs = {}): boolean {
    if (!condition) return true;
    const { arg, global: globalName } = condition;
    if ((arg === undefined) === (globalName === undefined)) {
        throw new Error('Условие аргумента: нужен ровно один из arg и global');
    }
    const tests = (['truthy', 'eq', 'neq', 'exists'] as const).filter((key) => key in condition);
    if (tests.length > 1) throw new Error('Условие аргумента: нужна ровно одна проверка');
    const value = arg !== undefined ? args[arg] : globals[globalName as string];
    if ('eq' in condition) return isEqual(value, condition.eq);
    if ('neq' in condition) return !isEqual(value, condition.neq);
    if ('exists' in condition) return condition.exists ? value !== undefined : value === undefined;
    const truthy = condition.truthy ?? true;
    return truthy ? Boolean(value) : !value;
}

/** Значения, при которых проверка условия даёт `true` (для подбора управляющего аргумента). */
function satisfyingValues(condition: ArgCondition, control: StoryArgType | undefined): ArgValue[] {
    if ('eq' in condition) return [condition.eq as ArgValue];
    if ('neq' in condition) {
        const candidates: ArgValue[] = control?.options ? [...control.options] : [true, false, 'value'];
        return candidates.filter((value) => !isEqual(value, condition.neq));
    }
    if ('exists' in condition) return condition.exists ? [control?.options?.[0] ?? true] : [undefined];
    return (condition.truthy ?? true) ? [true] : [false];
}

/**
 * Подбирает аргументы, при которых аргумент `target` со значением `value` включён. Storybook проверяет условие по
 * значению управляющего аргумента независимо от того, виден ли он сам, поэтому достаточно выставить управляющий
 * аргумент условия цели; взаимные ссылки (`required` ↔ `optional`) подбор не зацикливают. `undefined` — условие
 * невыполнимо (глобальное условие или нет подходящего значения).
 */
export function satisfy(
    target: string,
    value: ArgValue,
    argTypes: readonly StoryArgType[],
    base: PointArgs,
): PointArgs | undefined {
    const byName = new Map(argTypes.map((argType) => [argType.name, argType]));
    const args: PointArgs = { ...base, [target]: value };
    const condition = byName.get(target)?.condition;
    if (includeArg(condition, args)) return args;
    if (!condition?.arg || condition.arg === target) return undefined; // глобальное условие задаёт тема прогона
    for (const candidate of satisfyingValues(condition, byName.get(condition.arg))) {
        const next = { ...args, [condition.arg]: candidate };
        if (includeArg(condition, next)) return next;
    }
    return undefined;
}

/** Аргументы, которые Storybook не передаёт компоненту при данных значениях (условие ложно). */
export function hiddenArgs(argTypes: readonly StoryArgType[], args: PointArgs, globals: PointArgs = {}): string[] {
    return argTypes.filter((argType) => !includeArg(argType.condition, args, globals)).map(({ name }) => name);
}
