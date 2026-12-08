import type { ComponentManifest } from '../types/index.ts';

const CORE = '@salutejs/plasma-new-hope/styled-components';

/** Строки реэкспортов ядра из манифеста: значения и типы отдельно, как в index.ts sdds-serv. */
export const createReexportLines = (manifest?: ComponentManifest | null) => {
    const runtime = manifest?.reexports?.runtime ?? [];
    const types = manifest?.reexports?.types ?? [];
    const lines: string[] = [];
    if (runtime.length) {
        lines.push(`export { ${runtime.join(', ')} } from '${CORE}';`);
    }
    if (types.length) {
        lines.push(`export type { ${types.join(', ')} } from '${CORE}';`);
    }
    const coreTypes = manifest?.reexports?.coreTypes ?? [];
    if (coreTypes.length) {
        lines.push(`export type { ${coreTypes.join(', ')} } from '@salutejs/plasma-new-hope';`);
    }

    return lines;
};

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
    if (!manifest?.exports) return;
    if (empty || configurations.length !== 1 || configurations[0] !== 'default') {
        throw new Error(
            `${componentName}: the wrapper template imports ./${componentName}.config, so the component needs values and ` +
                `exactly one configuration "default" (got ${configurations.length ? configurations.join(', ') : 'none'}${empty ? ', no values' : ''}).`,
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
