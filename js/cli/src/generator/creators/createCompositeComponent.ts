import type { ComponentManifest } from '../types/index.ts';
import { createExtraLines, createReexportLines, wrapperExportNames } from './createComponentIndex.ts';
import { lowerFirstLetter, upperFirstLetter } from '../utils/index.ts';
import type { RuntimeSpecData } from '../componentBuilder/config.ts';
import { mergedComponentBlock, runtimeImport } from './createRuntimeSpec.ts';

/**
 * Компонент с несколькими appearance (Tabs: horizontal и vertical): у каждого свой базовый конфиг
 * ядра (`horizontalTabsConfig`, `verticalTabsConfig`) и свой файл конфига темы в подпапке appearance.
 * Обёртка выбирает пару по пропу из манифеста (`orientation`), как `Tabs` и `TabItem` в sdds-serv.
 */

/** Имя базового конфига ядра для appearance: horizontal + Tabs → horizontalTabsConfig. */
export const getAppearanceConfigName = (appearance: string, componentName: string) =>
    `${lowerFirstLetter(appearance)}${upperFirstLetter(componentName)}Config`;

/** Имя файла конфига темы для appearance: horizontal/HorizontalTabs.config.ts. */
export const getAppearanceConfigFile = (appearance: string, componentName: string) =>
    `${appearance}/${upperFirstLetter(appearance)}${componentName}.config`;

/**
 * Обёртка, выбирающая базовый конфиг ядра и конфиг темы по пропу appearance — как `Tabs` и `TabItem`
 * в sdds-serv. Ref пробрасывается: элементы списков (TabItem) используются контроллером по ref.
 */
export const createAppearanceWrapper = (
    componentName: string,
    componentDescription: string,
    appearances: { prop: string; default: string },
    names: string[],
    runtimeSpecs: ReadonlyArray<RuntimeSpecData | null> = [],
) => {
    const parts = names.map((name, index) => ({
        name,
        Local: `${upperFirstLetter(name)}${componentName}`,
        coreConfig: getAppearanceConfigName(name, componentName),
        themeConfig: `${lowerFirstLetter(name)}Config`,
        file: getAppearanceConfigFile(name, componentName),
        runtime: runtimeSpecs[index] ?? null,
    }));

    const branches = parts
        .filter((part) => part.name !== appearances.default)
        .map(
            (part) => `    if (props.${appearances.prop} === '${part.name}') {
        return <${part.Local} ref={ref} {...(props as any)} />;
    }`,
        )
        .join('\n');
    const defaultPart = parts.find((part) => part.name === appearances.default) ?? parts[0];

    return `import React, { ComponentProps, forwardRef } from 'react';
import { ${parts.map((part) => part.coreConfig).join(', ')}, component, mergeConfig${runtimeImport(runtimeSpecs)} } from '@salutejs/plasma-new-hope/styled-components';

${parts.map((part) => `import { config as ${part.themeConfig} } from './${part.file}';`).join('\n')}

${parts
    .map(
        (part) =>
            mergedComponentBlock({
                local: part.Local,
                merged: `merged${part.Local}Config`,
                mergeArgs: `${part.coreConfig}, ${part.themeConfig}`,
                runtime: part.runtime,
                specName: `runtime${part.Local}`,
                declare: 'export const',
            }),
    )
    .join('\n\n')}

export type ${componentName}Props = ${parts.map((part) => `ComponentProps<typeof ${part.Local}>`).join(' | ')};

/**
 * ${componentDescription}
 */
export const ${componentName} = forwardRef<HTMLElement, ${componentName}Props>((props, ref) => {
${branches}
    return <${defaultPart.Local} ref={ref} {...(props as any)} />;
});
`;
};

/** index.ts папки составного компонента: родитель, дочерние, дополнительные шаблоны и реэкспорты ядра. */
export const createCompositeIndex = (
    componentName: string,
    children: string[],
    extraExports: string[],
    manifest?: ComponentManifest | null,
    childManifests: Readonly<Record<string, ComponentManifest | null | undefined>> = {},
) => {
    // Шаблонную обёртку дочернего компонента генератор в папку родителя не копирует: `exports` у него не поддержан.
    const childWithExports = children.find((name) => childManifests[name]?.exports);
    if (childWithExports) {
        throw new Error(`${childWithExports}: "exports" in the manifest of a compose child of ${componentName} is not supported.`);
    }
    return [
        `export { ${wrapperExportNames(componentName, manifest).join(', ')} } from './${componentName}';`,
        ...children.map((name) => `export { ${name} } from './${name}';`),
        ...createExtraLines(extraExports),
        ...createReexportLines(manifest),
    ].join('\n');
};
