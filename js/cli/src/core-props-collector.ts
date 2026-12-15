/**
 * Пропсы корня компонентов ядра для API-меты (`coreProps`): TypeScript type checker по объявлениям пакета ядра.
 * Конфиг компонента выбирается так же, как его выбирает генератор: экспорт из манифеста или `<x>Config`; у компонента
 * с конфигами по appearance — все экспорты `<appearance><Name>Config`, если они есть. Пропсы корня — параметр компонента, который
 * возвращает `layout` конфига.
 */
import { relative, sep } from 'node:path';
import ts from 'typescript';

import { coreConfigExportName, type CoreExportNames } from './web-mapping/core-exports.ts';
import type { CoreProp, CorePropKind } from './web-mapping/core-props.ts';

export interface CorePropsManifest extends CoreExportNames {
    /** Конфиги по appearance: `{ prop, default }` или условный компонент `{ conditional: true }`. */
    appearances?: object | null;
}

export interface CorePropsResult {
    props: Map<string, CoreProp[]>;
    /** Компоненты, для которых конфиг ядра не найден. */
    missing: string[];
}

const compilerOptions = (baseUrl: string): ts.CompilerOptions => ({
    strict: true,
    skipLibCheck: true,
    noEmit: true,
    jsx: ts.JsxEmit.React,
    moduleResolution: ts.ModuleResolutionKind.Node10,
    esModuleInterop: true,
    allowSyntheticDefaultImports: true,
    baseUrl,
});

const isInside = (directory: string, file: string) => {
    const path = relative(directory, file);
    return !path.startsWith('..') && !path.split(sep).includes('node_modules');
};

/** Строковые литералы узла типа в порядке записи; ссылки на типы раскрываются checker'ом. */
function literalsInOrder(checker: ts.TypeChecker, node: ts.TypeNode | undefined, out: string[]) {
    if (!node) return;
    if (ts.isUnionTypeNode(node)) {
        node.types.forEach((member) => literalsInOrder(checker, member, out));
    } else if (ts.isParenthesizedTypeNode(node)) {
        literalsInOrder(checker, node.type, out);
    } else if (ts.isLiteralTypeNode(node) && ts.isStringLiteral(node.literal)) {
        out.push(node.literal.text);
    } else {
        const type = checker.getTypeFromTypeNode(node);
        (type.isUnion() ? type.types : [type]).forEach((part) => {
            if (part.isStringLiteral()) out.push(part.value);
        });
    }
}

/** Описание пропа одной ветки; `undefined` — в ветке проп запрещён (`never`). */
function describeProp(checker: ts.TypeChecker, symbol: ts.Symbol, packageDirectory: string): CoreProp | undefined {
    const name = symbol.getName();
    const declarations = symbol.getDeclarations() ?? [];
    // INFO: Пропсы, объявленные не в ядре (атрибуты HTML из @types/react), не обещают принимать имя стиля.
    if (!declarations.some((declaration) => isInside(packageDirectory, declaration.getSourceFile().fileName))) {
        return { name, kind: 'other' };
    }

    const type = checker.getNonNullableType(checker.getTypeOfSymbol(symbol));
    if (type.flags & ts.TypeFlags.Never) return undefined;
    const parts = type.isUnion() ? type.types : [type];
    if (parts.some((part) => part.flags & ts.TypeFlags.String)) {
        return { name, kind: 'string' };
    }
    if (parts.length > 0 && parts.every((part) => part.isStringLiteral())) {
        const available = new Set(parts.map((part) => (part as ts.StringLiteralType).value));
        const ordered: string[] = [];
        declarations.forEach((declaration) =>
            literalsInOrder(checker, (declaration as ts.PropertySignature).type, ordered),
        );
        parts.forEach((part) => ordered.push((part as ts.StringLiteralType).value));
        const values = [...new Set(ordered)].filter((value) => available.has(value));
        return { name, kind: 'literals', values };
    }
    if (parts.length > 0 && parts.every((part) => part.flags & ts.TypeFlags.BooleanLiteral)) {
        return { name, kind: 'boolean' };
    }
    return { name, kind: 'other' };
}

/** Объединение описаний одного пропа из нескольких конфигов (appearance). */
function mergeProp(left: CoreProp, right: CoreProp): CoreProp {
    if (left.kind === right.kind) {
        return left.kind === 'literals'
            ? { ...left, values: [...new Set([...(left.values ?? []), ...(right.values ?? [])])] }
            : left;
    }
    const kind: CorePropKind = left.kind === 'string' || right.kind === 'string' ? 'string' : 'other';
    return { name: left.name, kind };
}

/** Пропсы корня по веткам: у объединения типов пропсов — свойства каждой ветки отдельно. */
function rootProps(checker: ts.TypeChecker, config: ts.Symbol): ts.Symbol[] | undefined {
    let type = checker.getTypeOfSymbol(config);
    const factory = type.getCallSignatures()[0];
    if (factory) type = factory.getReturnType();
    const layout = type.getProperty('layout');
    if (!layout) return undefined;
    const component = checker.getTypeOfSymbol(layout).getCallSignatures()[0]?.getReturnType();
    const parameter = component?.getCallSignatures()[0]?.getParameters()[0];
    if (!parameter) return undefined;
    const props = checker.getTypeOfSymbol(parameter);
    return props.isUnion() ? props.types.flatMap((branch) => branch.getProperties()) : props.getProperties();
}

/**
 * Пропсы корня каждого компонента из `components` по экспортам модуля `entry`. `packageDirectory` отделяет
 * объявления ядра от внешних (`@types/react`), `baseUrl` — для импортов `src/...` в исходниках.
 */
export function collectCoreProps(options: {
    entry: string;
    packageDirectory: string;
    baseUrl: string;
    components: string[];
    manifests: Record<string, CorePropsManifest>;
}): CorePropsResult {
    const program = ts.createProgram([options.entry], compilerOptions(options.baseUrl));
    const checker = program.getTypeChecker();
    const entry = program.getSourceFile(options.entry);
    const module = entry && checker.getSymbolAtLocation(entry);
    if (!module) {
        return { props: new Map(), missing: [...options.components] };
    }
    const exports = new Map(checker.getExportsOfModule(module).map((symbol) => [symbol.getName(), symbol]));
    const resolveAlias = (symbol: ts.Symbol) =>
        symbol.flags & ts.SymbolFlags.Alias ? checker.getAliasedSymbol(symbol) : symbol;

    const props = new Map<string, CoreProp[]>();
    const missing: string[] = [];
    for (const component of options.components) {
        const manifest = options.manifests[component];
        const pattern = new RegExp(`^[a-z]+${component}Config$`);
        // INFO: Конфиги по appearance (horizontalTabsConfig, verticalTabsConfig) есть не у всех компонентов с
        // INFO: appearances в манифесте: у Autocomplete, DatePicker и других appearance — разные конфиги одного ядра.
        const byAppearance = manifest?.appearances ? [...exports.keys()].filter((name) => pattern.test(name)) : [];
        const names = byAppearance.length > 0 ? byAppearance : [coreConfigExportName(component, manifest)];
        const configs = names.map((name) => exports.get(name)).filter((symbol): symbol is ts.Symbol => Boolean(symbol));

        const merged = new Map<string, CoreProp>();
        let found = false;
        for (const config of configs) {
            const symbols = rootProps(checker, resolveAlias(config));
            if (!symbols) continue;
            found = true;
            for (const symbol of symbols) {
                const prop = describeProp(checker, symbol, options.packageDirectory);
                if (!prop) continue;
                const known = merged.get(prop.name);
                merged.set(prop.name, known ? mergeProp(known, prop) : prop);
            }
        }
        if (!found) {
            missing.push(component);
            continue;
        }
        props.set(
            component,
            [...merged.values()].sort((left, right) => (left.name < right.name ? -1 : left.name > right.name ? 1 : 0)),
        );
    }
    return { props, missing };
}
