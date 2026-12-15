import { existsSync, readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { Config, resolveSelectedProps } from './index';
import type { ComponentAPI, Meta, PropConfig } from './type';

/**
 * Общие примеры порядка перекрытия из `js/cli`: тот же набор проверяет генератор (`buildRuntimeRules`,
 * `createComponentConfig`). Фикстура — данные, а не модель сервиса.
 */
const FIXTURE = resolve(
    dirname(fileURLToPath(import.meta.url)),
    '../../../../../cli/src/web-mapping/__fixtures__/override-order.json',
);

type Values = Record<string, string | number | boolean | null>;
/** Член пересечения или выбор: `size=xs` или `{ size: 'xs' }`. */
type Members = string[] | Record<string, string | boolean>;

interface OrderExample {
    name: string;
    variations: Array<{ name: string; colorScheme?: boolean }>;
    invariant?: Values;
    styles?: Record<string, Values>;
    combinations?: Array<{ members: Members; values: Values }>;
    cases: Array<{ selected: Members; expected: Values }>;
}

const pairs = (members: Members): Array<[string, string]> =>
    Array.isArray(members)
        ? members.map((item) => {
              const [variation, ...style] = item.split('=');
              return [variation, style.join('=')];
          })
        : Object.entries(members).map(([variation, style]) => [variation, String(style)]);

const styleID = (variation: string, style: string) => `${variation}=${style}`;

/** Пример фикстуры как модель редактора: ID стиля — `<вариация>=<стиль>`, свойства — литералы типа `value`. */
const configOf = (example: OrderExample) => {
    const props = (values: Values = {}): PropConfig[] =>
        Object.entries(values).map(([id, value]) => ({ id, value: value === null ? undefined : String(value) }));
    const names = new Set<string>();
    const collect = (values: Values = {}) => Object.keys(values).forEach((name) => names.add(name));
    collect(example.invariant);
    Object.values(example.styles ?? {}).forEach(collect);
    example.combinations?.forEach(({ values }) => collect(values));
    example.cases.forEach(({ expected }) => collect(expected));
    const stylesByVariation = new Map<string, string[]>();
    const addStyle = (variation: string, style: string) => {
        const list = stylesByVariation.get(variation) ?? [];
        if (!list.includes(style)) stylesByVariation.set(variation, [...list, style]);
    };
    Object.keys(example.styles ?? {}).forEach((key) => pairs([key]).forEach(([v, s]) => addStyle(v, s)));
    example.combinations?.forEach(({ members }) => pairs(members).forEach(([v, s]) => addStyle(v, s)));
    example.cases.forEach(({ selected }) => pairs(selected).forEach(([v, s]) => addStyle(v, s)));
    const api: ComponentAPI[] = [...names].map((name) => ({
        id: name,
        name,
        type: 'value',
        variations: null,
        platformMappings: { xml: null, compose: null, ios: null, web: [{ name }] },
    }));
    const meta: Meta = {
        name: example.name,
        description: '',
        sources: {
            api,
            variations: example.variations.map(({ name }) => ({ id: name, name })),
            configs: [
                {
                    id: 'default',
                    name: 'default',
                    config: {
                        colorSchemeVariationID: example.variations.find((item) => item.colorScheme)?.name ?? null,
                        defaultVariations: [],
                        invariantProps: props(example.invariant),
                        variations: example.variations.map(({ name }) => ({
                            id: name,
                            styles: (stylesByVariation.get(name) ?? []).map((style) => ({
                                id: styleID(name, style),
                                name: style,
                                intersections: null,
                                props: props(example.styles?.[styleID(name, style)]),
                            })),
                        })),
                        combinations: (example.combinations ?? []).map(({ members, values }) => ({
                            styleIDs: pairs(members).map(([v, s]) => styleID(v, s)),
                            props: props(values),
                        })),
                    },
                },
            ],
        },
    };
    return new Config(meta);
};

const examples: OrderExample[] = existsSync(FIXTURE) ? JSON.parse(readFileSync(FIXTURE, 'utf8')) : [];

describe('порядок перекрытия по общей фикстуре js/cli', () => {
    // Фикстуру создаёт задача генератора (5.8); пока её нет, проверка пропускается.
    it.skipIf(!existsSync(FIXTURE))('фикстура содержит примеры', () => {
        expect(examples.length).toBeGreaterThan(0);
    });

    for (const example of examples) {
        it(example.name, () => {
            const config = configOf(example);
            for (const { selected, expected } of example.cases) {
                const resolved = resolveSelectedProps(
                    config,
                    pairs(selected).map(([v, s]) => styleID(v, s)),
                );
                const actual = Object.fromEntries(
                    Object.keys(expected).map((name) => [name, resolved.get(name)?.prop.getValue() ?? null]),
                );
                const wanted = Object.fromEntries(
                    Object.entries(expected).map(([name, value]) => [name, value === null ? null : String(value)]),
                );
                expect(actual, `${example.name}: ${JSON.stringify(selected)}`).toEqual(wanted);
            }
        });
    }
});
