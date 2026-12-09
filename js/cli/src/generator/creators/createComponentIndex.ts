import type { ComponentManifest } from '../types/index.ts';

const CORE = '@salutejs/plasma-new-hope/styled-components';

/** Строки реэкспортов ядра из манифеста: значения и типы отдельно, как в index.ts sdds-serv; пустые группы пропускаются. */
export const createReexportLines = (manifest?: ComponentManifest | null) =>
    [
        { keyword: 'export', names: manifest?.reexports?.runtime, from: CORE },
        { keyword: 'export type', names: manifest?.reexports?.types, from: CORE },
        { keyword: 'export type', names: manifest?.reexports?.coreTypes, from: '@salutejs/plasma-new-hope' },
    ]
        .filter(({ names }) => names?.length)
        .map(({ keyword, names, from }) => `${keyword} { ${names!.join(', ')} } from '${from}';`);

/** Имена строки реэкспорта обёртки: `exports` манифеста вместо имени компонента и локальные экспорты обёртки. */
export const wrapperExportNames = (componentName: string, manifest?: ComponentManifest | null) => [
    ...(manifest?.exports ?? [componentName]),
    ...(manifest?.reexports?.local ?? []),
];

/** Имена экспортов вместо `<X>` знает только шаблонная обёртка: сгенерированная экспортирует `<X>`. */
export const assertWrapperExports = (componentName: string, manifest: ComponentManifest | null | undefined, hasWrapper: boolean) => {
    if (manifest?.exports && !hasWrapper) {
        throw new Error(
            `${componentName}: the manifest lists "exports", but templates/${componentName} has no wrapper ${componentName}.ts or ${componentName}.tsx.`,
        );
    }
};

/**
 * Обёртка с `exports` (Skeleton) импортирует конфиг темы `./<X>.config`: он пишется только у непустого компонента с
 * единственной конфигурацией `default`. Иначе пакет не собрался бы — генерация останавливается с именем компонента.
 */
export const assertExportsWrapperConfig = (
    componentName: string,
    manifest: ComponentManifest | null | undefined,
    configurations: readonly string[],
    empty: boolean,
) => {
    if (manifest?.exports && (empty || configurations.join() !== 'default')) {
        throw new Error(
            `${componentName}: the wrapper template imports ./${componentName}.config, so the component needs values and ` +
                `exactly one configuration "default" (configurations: [${configurations.join(', ')}], values: ${!empty}).`,
        );
    }
};

/** Дополнительные файлы из `templates/<X>/` (TabsController, BodySizes): экспортируются целиком. */
export const createExtraLines = (extraExports: string[]) => extraExports.map((name) => `export * from './${name}';`);

export const createComponentIndex = (componentName: string, manifest?: ComponentManifest | null, extraExports: string[] = []) => {
    const localTypes = manifest?.reexports?.localTypes ?? [];
    const siblings = manifest?.siblings ?? [];

    return [
        `export { ${wrapperExportNames(componentName, manifest).join(', ')} } from './${componentName}';`,
        ...(localTypes.length ? [`export type { ${localTypes.join(', ')} } from './${componentName}';`] : []),
        ...siblings.map(({ name }) => `export { ${name} } from './${name}';`),
        ...createExtraLines(extraExports),
        ...createReexportLines(manifest),
    ].join('\n');
};
