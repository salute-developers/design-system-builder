import type { RuntimeSpecData } from '../componentBuilder/config.ts';
import { indentedLine } from '../utils/index.ts';

/**
 * Рантайм-пропсы в файле обёртки: спецификация `{ keys, rules }` и вызов `withRuntimeProps` ядра. Ключи — из API-меты,
 * правила — значения `enum` конфигурации в общем порядке перекрытия; `withRuntimeProps` вычисляет `_runtimeProps`
 * компонента по пропсам потребителя, сведённым с `defaults` конфига.
 */

/**
 * Импорт обёртки ядра и типа спецификации для списка импортов из `styled-components`: только если у компонента есть
 * рантайм-проп. Тип нужен объявлению: правила с разным набором ключей `when` без него выводятся с `undefined`.
 */
export const runtimeImport = (specs: ReadonlyArray<RuntimeSpecData | null | undefined>) =>
    specs.some(Boolean) ? ', withRuntimeProps, type RuntimeSpec' : '';

const literal = (value: string | boolean) =>
    typeof value === 'boolean' ? String(value) : `'${value.replace(/\\/g, '\\\\').replace(/'/g, "\\'")}'`;

const objectKey = (key: string) => (/^[A-Za-z_$][\w$]*$/.test(key) ? key : literal(key));

const inlineObject = (value: Record<string, string | boolean>) => {
    const entries = Object.entries(value).map(([key, item]) => `${objectKey(key)}: ${literal(item)}`);
    return entries.length === 0 ? '{}' : `{ ${entries.join(', ')} }`;
};

/** `const <name>: RuntimeSpec = { keys: { ... }, rules: [ ... ] };` */
export const runtimeSpecDeclaration = (name: string, { keys, rules }: RuntimeSpecData) => {
    const keyLines = Object.entries(keys).map(([key, spec]) =>
        indentedLine(`${objectKey(key)}: { values: [${spec.values.map(literal).join(', ')}], default: ${literal(spec.default)} },`, 2),
    );
    const ruleLines = rules.map((rule) =>
        indentedLine(`{ when: ${inlineObject(rule.when)}, props: ${inlineObject(rule.props)} },`, 2),
    );

    return [
        `const ${name}: RuntimeSpec = {`,
        indentedLine('keys: {', 1),
        ...keyLines,
        indentedLine('},', 1),
        ...(ruleLines.length > 0 ? [indentedLine('rules: [', 1), ...ruleLines, indentedLine('],', 1)] : [indentedLine('rules: [],', 1)]),
        '};',
    ].join('\n');
};

/**
 * Результат `component(...)`, обёрнутый в `withRuntimeProps`, если спецификация есть; иначе выражение как есть.
 * `mergedConfig` — имя сведённого конфига: его `defaults` участвуют в сопоставлении правил.
 */
export const withRuntime = (expression: string, spec: RuntimeSpecData | null | undefined, specName: string, mergedConfig: string) =>
    spec ? `withRuntimeProps(${expression}, ${specName}, ${mergedConfig}.defaults)` : expression;

/** Объявление спецификации и пустая строка после неё; без спецификации — ничего. */
export const runtimeSpecBlock = (spec: RuntimeSpecData | null | undefined, specName: string) =>
    spec ? `${runtimeSpecDeclaration(specName, spec)}\n\n` : '';

/**
 * Сведённый конфиг и компонент обёртки: объявление спецификации (если есть), `const <merged> = mergeConfig(...)` и
 * `<declare> <local> = component(<merged>)`, обёрнутый в `withRuntimeProps` при спецификации. Один блок на все шаблоны
 * обёрток, чтобы они не расходились.
 */
export const mergedComponentBlock = ({
    local,
    merged,
    mergeArgs,
    runtime,
    specName,
    declare = 'const',
    cast = '',
}: {
    local: string;
    merged: string;
    mergeArgs: string;
    runtime: RuntimeSpecData | null | undefined;
    specName: string;
    declare?: 'const' | 'export const';
    cast?: string;
}) =>
    `${runtimeSpecBlock(runtime, specName)}const ${merged} = mergeConfig(${mergeArgs});
${declare} ${local} = ${withRuntime(`component(${merged})`, runtime, specName, merged)}${cast};`;

