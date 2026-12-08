import type { ComponentManifest } from '../types/index.ts';
import { getPlasmaConfigName, lowerFirstLetter, upperFirstLetter } from '../utils/index.ts';
import { appearanceConfigFile, appearanceIdentifier, appearanceKey } from '../utils/appearanceName.ts';
import type { RuntimeSpecData } from '../componentBuilder/config.ts';
import { mergedComponentBlock, runtimeImport } from './createRuntimeSpec.ts';

/** Спецификация рантайм-пропсов на каждый appearance (по порядку имён); `null` — компонента без рантайм-пропа. */
type RuntimeSpecs = ReadonlyArray<RuntimeSpecData | null>;

/**
 * Приведение типа результата `component(...)`, как у Modal, Popup, Tooltip в sdds-serv:
 * ядро отдаёт слишком общий тип, и потребителю нужны пропсы конкретного компонента.
 * Тип берётся из `@salutejs/plasma-new-hope/styled-components`, а не из локального index.ts,
 * чтобы не плодить циклический импорт.
 */
/** `export type XProps = ComponentProps<typeof XComponent>`, если так делает обёртка sdds-serv. */
const localPropsType = (componentName: string, wrapper?: ComponentManifest | null) =>
    (wrapper?.reexports?.localTypes ?? []).includes(`${componentName}Props`)
        ? `\nexport type ${componentName}Props = ComponentProps<typeof ${componentName}Component>;\n`
        : '';

const castParts = (wrapper?: ComponentManifest | null) => {
    const props = wrapper?.castToProps;
    if (!props) {
        return { reactImport: '', coreImport: '', cast: '' };
    }

    return {
        reactImport: `import type { ForwardRefExoticComponent, RefAttributes } from 'react';\n`,
        coreImport: `${props}, `,
        cast: ` as ForwardRefExoticComponent<${props} & RefAttributes<HTMLDivElement>>`,
    };
};

/** Части условной обёртки: идентификаторы, файл конфига и спецификация рантайм-пропсов каждого appearance. */
const conditionalParts = (componentName: string, appearanceNames: string[], runtimeSpecs: RuntimeSpecs) =>
    // Имя конфигурации — значение `appearance`; идентификаторы и файлы строятся из его camelCase-формы.
    appearanceNames.map((name, index) => {
        const identifier = appearanceIdentifier(componentName, name);
        return {
            name,
            key: appearanceKey(name),
            Identifier: upperFirstLetter(identifier),
            Local: `${componentName}${upperFirstLetter(identifier)}`,
            alias: `${lowerFirstLetter(identifier)}Config`,
            file: appearanceConfigFile(componentName, name),
            runtime: runtimeSpecs[index] ?? null,
        };
    });

/**
 * Обёртка над несколькими appearance с одним базовым конфигом ядра (Range: default и clear):
 * `createConditionalComponent` ядра выбирает реализацию по пропу `appearance`, как в sdds-serv.
 */
export const createConditionalComponent = (
    componentName: string,
    componentDescription: string,
    appearanceNames: string[],
    configName: string,
    runtimeSpecs: RuntimeSpecs = [],
) => {
    const parts = conditionalParts(componentName, appearanceNames, runtimeSpecs);

    return `import { ${configName}, component, mergeConfig, createConditionalComponent${runtimeImport(runtimeSpecs)} } from '@salutejs/plasma-new-hope/styled-components';

${parts.map((part) => `import { config as ${part.alias} } from './${part.file}';`).join('\n')}

${parts
    .map(
        (part) =>
            mergedComponentBlock({
                local: part.Local,
                merged: `merged${part.Identifier}Config`,
                mergeArgs: `${configName}, ${part.alias}`,
                runtime: part.runtime,
                specName: `runtime${part.Identifier}`,
                declare: 'export const',
            }),
    )
    .join('\n\n')}

/**
 * ${componentDescription}
 */
export const ${componentName} = createConditionalComponent({
${parts.map((part) => `    ${part.key}: ${part.Local},`).join('\n')}
});
`;
};

const createSingleComponent = (
    componentName: string,
    componentDescription: string,
    configName: string,
    wrapper?: ComponentManifest | null,
    runtime: RuntimeSpecData | null = null,
) => {
    const { reactImport, coreImport, cast } = castParts(wrapper);
    const propsType = localPropsType(componentName, wrapper);
    const propsImport = propsType ? `import type { ComponentProps } from 'react';\n` : '';

    return `${propsImport}${reactImport}import { ${coreImport}${configName}, component, mergeConfig${runtimeImport([runtime])} } from '@salutejs/plasma-new-hope/styled-components';

import { config } from './${componentName}.config';

${mergedComponentBlock({ local: `${componentName}Component`, merged: 'mergedConfig', mergeArgs: `${configName}, config`, runtime, specName: 'runtime', cast })}
${propsType}
/**
 * ${componentDescription}
 */
export const ${componentName} = ${componentName}Component;
`;
};

export const createEmptyComponent = (
    componentName: string,
    componentDescription: string,
    coreConfigExport?: string | null,
    wrapper?: ComponentManifest | null,
    runtime: RuntimeSpecData | null = null,
) => {
    const configName = getPlasmaConfigName(componentName, coreConfigExport);
    const { reactImport, coreImport, cast } = castParts(wrapper);

    return `${reactImport}import { ${coreImport}${configName}, component, mergeConfig${runtimeImport([runtime])} } from '@salutejs/plasma-new-hope/styled-components';

${mergedComponentBlock({ local: `${componentName}Component`, merged: 'mergedConfig', mergeArgs: configName, runtime, specName: 'runtime', cast })}

/**
 * ${componentDescription}
 */
export const ${componentName} = ${componentName}Component;
`;
};

/**
 * Дженерик-обёртка, как Select, Combobox, Dropdown в sdds-serv: `fixedForwardRef` сохраняет
 * параметр типа элемента списка, вариации конфига темы берутся из типа сгенерированного компонента,
 * остальные пропсы — из типа ядра. Список вариаций выводится из конфига (`keyof typeof config['variations']`),
 * как в каноничной форме Autocomplete, а не перечисляется руками.
 */
export const createGenericComponent = (
    componentName: string,
    componentDescription: string,
    coreConfigExport: string | null | undefined,
    generic: NonNullable<ComponentManifest['generic']>,
    appearanceNames: string[] = ['default'],
    runtimeSpecs: RuntimeSpecs = [],
) => {
    const configName = getPlasmaConfigName(componentName, coreConfigExport);
    const { propsType, itemType, refElement } = generic;
    const propsAlias = propsType === `${componentName}Props` ? `${propsType} as ${propsType}NewHope` : propsType;
    const coreProps = propsType === `${componentName}Props` ? `${propsType}NewHope` : propsType;

    if (appearanceNames.length > 1) {
        return createGenericConditionalComponent(componentName, componentDescription, configName, generic, appearanceNames, {
            propsAlias,
            coreProps,
        }, runtimeSpecs);
    }
    const runtime = runtimeSpecs[0] ?? null;

    return `import React, { ComponentProps, ForwardedRef } from 'react';
import { ${configName}, component, mergeConfig, fixedForwardRef${runtimeImport([runtime])} } from '@salutejs/plasma-new-hope/styled-components';
import type { ${propsAlias}, ${itemType}, DistributiveOmit, DistributivePick } from '@salutejs/plasma-new-hope';

import { config } from './${componentName}.config';

${mergedComponentBlock({ local: `${componentName}Component`, merged: 'mergedConfig', mergeArgs: `${configName}, config`, runtime, specName: 'runtime' })}

type PropsFromConfig = keyof typeof config['variations'];

export type ${componentName}Props<T extends ${itemType}> = DistributiveOmit<${coreProps}<T>, PropsFromConfig> &
    DistributivePick<ComponentProps<typeof ${componentName}Component>, PropsFromConfig>;

const ${componentName}WithoutRef = <T extends ${itemType}>(props: ${componentName}Props<T>, ref: ForwardedRef<${refElement}>) => {
    return <${componentName}Component ref={ref} {...(props as any)} />;
};

/**
 * ${componentDescription}
 */
export const ${componentName} = fixedForwardRef(${componentName}WithoutRef);
`;
};

/**
 * Дженерик-обёртка над несколькими appearance (Select: default и clear), как `Select.tsx` в sdds-serv: компонент
 * на каждый appearance, выбор через `createConditionalComponent` по пропу `appearance`, параметр типа элемента
 * списка сохраняет `fixedForwardRef`.
 */
const createGenericConditionalComponent = (
    componentName: string,
    componentDescription: string,
    configName: string,
    { itemType, refElement }: NonNullable<ComponentManifest['generic']>,
    appearanceNames: string[],
    { propsAlias, coreProps }: { propsAlias: string; coreProps: string },
    runtimeSpecs: RuntimeSpecs = [],
) => {
    const parts = conditionalParts(componentName, appearanceNames, runtimeSpecs);

    return `import React, { ComponentProps, ForwardedRef } from 'react';
import { ${configName}, component, mergeConfig, fixedForwardRef, createConditionalComponent${runtimeImport(runtimeSpecs)} } from '@salutejs/plasma-new-hope/styled-components';
import type { ${propsAlias}, ${itemType}, DistributiveOmit, DistributivePick } from '@salutejs/plasma-new-hope';

${parts.map((part) => `import { config as ${part.alias} } from './${part.file}';`).join('\n')}

${parts
    .map(
        (part) =>
            mergedComponentBlock({
                local: part.Local,
                merged: `merged${part.Identifier}Config`,
                mergeArgs: `${configName}, ${part.alias}`,
                runtime: part.runtime,
                specName: `runtime${part.Identifier}`,
            }),
    )
    .join('\n\n')}

const ${componentName}Component = createConditionalComponent({
${parts.map((part) => `    ${part.key}: ${part.Local},`).join('\n')}
});

type PropsFromConfig = ${parts.map((part) => `keyof typeof ${part.alias}['variations']`).join(' | ')};

export type ${componentName}Props<T extends ${itemType}> = DistributiveOmit<${coreProps}<T>, PropsFromConfig> &
    DistributivePick<ComponentProps<typeof ${parts[0].Local}>, PropsFromConfig> & {
        appearance?: ${parts.map((part) => `'${part.name}'`).join(' | ')};
    };

const ${componentName}WithoutRef = <T extends ${itemType}>(props: ${componentName}Props<T>, ref: ForwardedRef<${refElement}>) => {
    return <${componentName}Component ref={ref} {...(props as any)} />;
};

/**
 * ${componentDescription}
 */
export const ${componentName} = fixedForwardRef(${componentName}WithoutRef);
`;
};

export const createComponent = (
    componentName: string,
    componentDescription: string,
    coreConfigExport?: string | null,
    wrapper?: ComponentManifest | null,
    runtime: RuntimeSpecData | null = null,
) => createSingleComponent(componentName, componentDescription, getPlasmaConfigName(componentName, coreConfigExport), wrapper, runtime);
