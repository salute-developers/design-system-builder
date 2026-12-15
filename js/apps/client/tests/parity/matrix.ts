import { includeArg, satisfy } from './conditions.ts';
import { nameKey } from './mapping.ts';
import type { ArgValue, Finding, MatrixPoint, PairMapping, PointArgs, PointState, StoryArgType } from './types.ts';

export const STATES: readonly PointState[] = ['hover', 'focus', 'active'];

/**
 * Результат построения матрицы: точки, находки о невыполнимых условиях и исходная точка сценариев поведения —
 * первое сочетание основных вариаций при оформлении по умолчанию, в любом режиме матрицы.
 */
export type MatrixBuild = Readonly<{ points: MatrixPoint[]; findings: Finding[]; scenarioBase?: MatrixPoint }>;

const cartesian = <T>(lists: readonly (readonly T[])[]): T[][] =>
    lists.reduce<T[][]>((acc, list) => acc.flatMap((prefix) => list.map((item) => [...prefix, item])), [[]]);

const describe = (args: PointArgs, base: PointArgs) =>
    Object.entries(args)
        .filter(([name, value]) => base[name] !== value)
        .map(([name, value]) => `${name}=${String(value)}`)
        .join(', ') || 'по умолчанию';

/**
 * Аргументы точки полного перебора: значение аргумента, условие которого в этом сочетании не выполняется (Storybook его
 * не передаёт), возвращается к исходному, пока все заданные значения не станут допустимыми. Так сочетание не
 * отбрасывается целиком из-за, например, `hintSize` без `hasHint`.
 */
function fullArgs(changes: PointArgs, base: PointArgs, byName: ReadonlyMap<string, StoryArgType>): PointArgs {
    const args: PointArgs = { ...base, ...changes };
    for (let changed = true; changed; ) {
        changed = false;
        for (const name of Object.keys(changes)) {
            if (args[name] === base[name] || includeArg(byName.get(name)?.condition, args)) continue;
            if (name in base) args[name] = base[name];
            else delete args[name];
            changed = true;
        }
    }
    return args;
}

/**
 * Строит матрицу пары историй: сочетания основных вариаций на каждом оформлении; прочие вариации и пропсы по одному
 * на сочетании и оформлении по умолчанию; состояния на сочетаниях основных вариаций при оформлении по умолчанию.
 * `full` — полное произведение всех вариаций и значений пропсов вместо точек сочетаний, вариаций и пропсов (значение,
 * которое условие Storybook в сочетании не допускает, не задаётся, одинаковые точки не повторяются); состояния строятся
 * так же.
 */
export function buildMatrix(
    mapping: PairMapping,
    primaryVariations: readonly string[],
    full = false,
    states: readonly PointState[] = STATES,
): MatrixBuild {
    const points: MatrixPoint[] = [];
    const findings: Finding[] = [];
    const appearanceExplained = mapping.findings.some(({ kind }) => kind === 'appearance-not-passed');
    const variationNames = Object.keys(mapping.variationStyles);
    const withArg = variationNames.filter((name) => mapping.variationArgs[name] !== undefined);
    const primaryKeys = new Set(primaryVariations.map(nameKey));
    const primary = withArg.filter((name) => primaryKeys.has(nameKey(name)));
    const others = withArg.filter((name) => !primaryKeys.has(nameKey(name)));
    const base: PointArgs = { ...mapping.baseArgs };

    const variationsOf = (args: PointArgs) =>
        Object.fromEntries(
            variationNames.map((name) => {
                const arg = mapping.variationArgs[name];
                const value = arg === undefined ? undefined : args[arg];
                return [name, typeof value === 'string' ? value : (mapping.variationStyles[name]?.[0] ?? '')];
            }),
        );

    const point = (
        kind: MatrixPoint['kind'],
        args: PointArgs,
        appearance: string,
        extra: Partial<Pick<MatrixPoint, 'state'>> = {},
    ): MatrixPoint => {
        const label = describe(args, base) + (extra.state ? ` · ${extra.state}` : '');
        return {
            id: `${kind}:${appearance}:${label}`,
            kind,
            appearance,
            variations: variationsOf(args),
            args,
            label: appearance === mapping.defaultAppearance ? label : `${appearance} · ${label}`,
            ...extra,
            ...(appearance !== mapping.defaultAppearance && appearanceExplained
                ? { explainedBy: 'appearance-not-passed' as const }
                : {}),
        };
    };
    const push = (...input: Parameters<typeof point>) => points.push(point(...input));

    /** Аргументы с выполненными условиями для набора изменений; `undefined` — условия невыполнимы. */
    const resolve = (changes: PointArgs, start: PointArgs): PointArgs | undefined => {
        let args: PointArgs | undefined = { ...start };
        for (const [name, value] of Object.entries(changes)) {
            args = args && satisfy(name, value, mapping.argTypes, args);
        }
        if (!args) return undefined;
        const byName = new Map(mapping.argTypes.map((argType) => [argType.name, argType]));
        const broken = Object.keys(changes).some((name) => !includeArg(byName.get(name)?.condition, args));
        return broken ? undefined : args;
    };

    const unsatisfiable = (subject: string) =>
        findings.push({
            kind: 'condition-unsatisfiable',
            component: mapping.component,
            story: mapping.storybookStory,
            subject,
            detail: 'Условие аргумента Storybook нельзя выполнить: точка не построена',
        });

    const appearanceArgs = (appearance: string): PointArgs =>
        'appearance' in mapping.baseArgs ? { appearance } : {};

    const primaryCombos = cartesian(
        primary.map((name) => (mapping.variationStyles[name] ?? []).map((style) => [name, style] as const)),
    );

    /** Аргументы сочетания основных вариаций при оформлении; `undefined` — условия невыполнимы. */
    const comboArgs = (combo: readonly (readonly [string, string])[], appearance: string) => {
        const changes: PointArgs = { ...appearanceArgs(appearance) };
        for (const [name, style] of combo) changes[mapping.variationArgs[name] as string] = style;
        return resolve(changes, base);
    };
    const first = primaryCombos[0] && comboArgs(primaryCombos[0], mapping.defaultAppearance);
    const scenarioBase = first && point('combination', first, mapping.defaultAppearance);

    if (full) {
        const propValues = mapping.props.map((prop) =>
            (prop.kind === 'boolean' ? [true, false] : (prop.options ?? [])).map((value) => [prop.name, value] as const),
        );
        const lists = [
            ...withArg.map((name) => (mapping.variationStyles[name] ?? []).map((style) => [name, style] as const)),
        ];
        const byName = new Map(mapping.argTypes.map((argType) => [argType.name, argType]));
        const seen = new Set<string>();
        for (const appearance of mapping.appearances) {
            for (const combo of cartesian([...lists, ...propValues])) {
                const changes: PointArgs = { ...appearanceArgs(appearance) };
                for (const [name, value] of combo) {
                    const arg = mapping.variationArgs[name];
                    changes[arg ?? name] = value as ArgValue;
                }
                const args = fullArgs(changes, base, byName);
                const key = `${appearance}|${JSON.stringify(Object.entries(args).sort(([a], [b]) => a.localeCompare(b)))}`;
                if (seen.has(key)) continue;
                seen.add(key);
                push('full', args, appearance);
            }
        }
        for (const combo of primaryCombos) {
            const args = comboArgs(combo, mapping.defaultAppearance);
            if (args) for (const state of states) push('state', args, mapping.defaultAppearance, { state });
        }
        return { points, findings, scenarioBase };
    }

    for (const appearance of mapping.appearances) {
        for (const combo of primaryCombos) {
            const args = comboArgs(combo, appearance);
            if (!args) {
                unsatisfiable(combo.map(([name, style]) => `${name}=${style}`).join(', '));
                continue;
            }
            push('combination', args, appearance);
            if (appearance !== mapping.defaultAppearance) continue;
            for (const state of states) push('state', args, appearance, { state });
        }
    }

    for (const name of others) {
        const arg = mapping.variationArgs[name] as string;
        for (const style of (mapping.variationStyles[name] ?? []).slice(1)) {
            const args = resolve({ [arg]: style }, base);
            if (args) push('variation', args, mapping.defaultAppearance);
            else unsatisfiable(`${name}=${style}`);
        }
    }

    for (const prop of mapping.props) {
        const values: ArgValue[] = prop.kind === 'boolean' ? [true, false] : [...(prop.options ?? [])];
        for (const value of values.filter((candidate) => candidate !== base[prop.name])) {
            // Условие может требовать другого оформления: тогда решатель сам выставит appearance.
            const args = resolve({ [prop.name]: value }, base);
            if (!args) {
                unsatisfiable(`${prop.name}=${String(value)}`);
                continue;
            }
            const appearance = typeof args.appearance === 'string' ? args.appearance : mapping.defaultAppearance;
            push('prop', args, appearance);
        }
    }

    return { points, findings, scenarioBase };
}
