import { compareCombinations } from '../../web-mapping/index.ts';
import { Config, type Prop, type Props } from '../componentBuilder/index.ts';
import type { ComponentManifest } from '../types/index.ts';
import { getPlasmaTokensName, indentedLine } from '../utils/index.ts';

type WebValueSource = Pick<Prop, 'setTemplateSelection'> & { getWebTokenValue: () => Record<string, string> | null | undefined };

/** CSS-значения свойства с шаблонами, выбранными по значениям вариаций места вывода. */
const webValueOf = (prop: WebValueSource, selection: Readonly<Record<string, string>>, configuration: string | undefined) => {
    prop.setTemplateSelection(selection, configuration);
    try {
        return prop.getWebTokenValue();
    } finally {
        prop.setTemplateSelection({});
    }
};

// Ключ значения — ключ объекта токенов ядра, в конфиге он становится `${buttonTokens.buttonHeight}`.
const keyFormat = (key: string, tokensName: string) => `$\{${tokensName}.${key}}`;

// Флаг без дефолта (`pilled`) в `defaults` не попадает: как в ядре, выключенное состояние —
// отсутствие ключа, а у самой вариации один стиль `true`, чтобы `PropsType` ядра дал `boolean`.
// Включённый по умолчанию флаг пишется булевым `true`: движок и `resolveRuntimeProps` сравнивают флаг с `true` строго.
// Выключенный (стиль не `true`) не выводится.
const getDefaults = (config: Config): Record<string, string | boolean> => {
    return config.getDefaults().reduce<Record<string, string | boolean>>((acc, item) => {
        if (!config.getVariation(item.getVariationID())?.isFlag()) {
            return { ...acc, [item.getVariation()]: item.getStyle() };
        }
        return item.getStyle() === 'true' ? { ...acc, [item.getVariation()]: true } : acc;
    }, {});
};

const getVariations = (config: Config): Record<string, any> => {
    return config.getVariations().reduce((variationsAcc, variation) => {
        const styles = variation.getStyles()?.reduce((stylesAcc, style) => {
            const selection = { [variation.getName()]: style.getName() };
            const props = style
                .getProps()
                .getList()
                .reduce((propsAcc, prop) => {
                    const result = webValueOf(prop as WebValueSource, selection, config.getConfigurationName());

                    return {
                        ...propsAcc,
                        ...result,
                    };
                }, {});

            const styleName = style.getName();

            return {
                ...stylesAcc,
                [styleName]: props,
            };
        }, {});

        const variationName = variation.getName();

        return {
            ...variationsAcc,
            [variationName]: styles,
        };
    }, {});
};

/** CSS-значения набора свойств: рантайм-пропсы (`enum`) значения не дают и в конфиг не попадают. */
const cssValuesOf = (
    props: Props,
    selection: Readonly<Record<string, string>>,
    configuration: string | undefined,
): Record<string, string> =>
    props.getList().reduce((acc, prop) => ({ ...acc, ...webValueOf(prop as WebValueSource, selection, configuration) }), {});

/**
 * Пересечения с CSS-значениями в порядке движка: по числу членов, затем по ключу членов. Пересечение только с
 * рантайм-пропсами не выводится.
 */
const getIntersections = (config: Config) =>
    config
        .getCombinations()
        .map((combination) => {
            const when = combination.getWhen();
            const selection = Object.fromEntries(Object.entries(when).map(([variation, style]) => [variation, String(style)]));
            return { when, values: cssValuesOf(combination.getProps(), selection, config.getConfigurationName()) };
        })
        .filter(({ values }) => Object.keys(values).length > 0)
        .sort((left, right) => compareCombinations(left.when, right.when));

const formatIntersections = (intersections: ReturnType<typeof getIntersections>, tokensName: string) =>
    intersections
        .map(({ when, values }) =>
            [
                indentedLine('{', 2),
                ...Object.entries(when).map(([variation, style]) =>
                    indentedLine(`${variation}: ${style === true ? 'true' : `'${style}'`},`, 3),
                ),
                indentedLine('style: css`', 3),
                ...Object.entries(values).map(([key, value]) =>
                    indentedLine(`${keyFormat(key, tokensName)}: ${value};`, 4),
                ),
                indentedLine('`,', 3),
                indentedLine('},', 2),
            ].join('\n'),
        )
        .join('\n');

const getInvariants = (config: Config): Record<string, string> => {
    return config
        .getInvariants()
        .getList()
        ?.reduce((propsAcc, prop) => {
            const result = webValueOf(prop as WebValueSource, {}, config.getConfigurationName());

            return {
                ...propsAcc,
                ...result,
            };
        }, {});
};

const formatDefaults = (defaults: Record<string, string | boolean>) => {
    return Object.entries(defaults)
        .map(([key, value]) => indentedLine(`${key}: ${value === true ? 'true' : `'${value}'`},`, 2))
        .join('\n');
};

/** Вызов функции вида по точкам перелома со значениями стиля: `${getBaseGridView({ [gridTokens.x]: '0rem' }, 'default')};`. */
const breakpointViewLine = (
    styleKey: string,
    styleValue: Record<string, any>,
    tokensName: string,
    breakpointView?: ComponentManifest['breakpointView'],
) => {
    if (!breakpointView) return null;
    const entries = Object.entries(styleValue).filter(([key]) => key.endsWith(breakpointView.paramSuffix));
    if (entries.length === 0) return null;
    const breakpoints = entries.map(([key, value]) => `[${tokensName}.${key}]: '${value}'`).join(', ');
    return indentedLine(`$\{${breakpointView.function}({ ${breakpoints} }, '${styleKey}')};`, 4);
};

const formatVariations = (
    variations: Record<string, any>,
    tokensName: string,
    breakpointView?: ComponentManifest['breakpointView'],
) => {
    return Object.entries(variations)
        .map(([variationKey, variationValue]) => {
            const formattedContentInner = Object.entries(variationValue)
                .map(([styleKey, styleValue]) => {
                    const viewLine = breakpointViewLine(styleKey, styleValue as Record<string, any>, tokensName, breakpointView);
                    const cssContent = [
                        ...(viewLine ? [viewLine] : []),
                        ...Object.entries(styleValue as any).map(([propKey, propValue]) =>
                            indentedLine(`${keyFormat(propKey, tokensName)}: ${propValue};`, 4),
                        ),
                    ].join('\n');

                    const isEmpty = cssContent.trim() === '';

                    // prettier-ignore
                    return isEmpty
                        ? indentedLine(`${styleKey}: css\`\`,`, 3)
                        : [
                            indentedLine(`${styleKey}: css\``, 3), 
                            cssContent, 
                            indentedLine('`,', 3)
                        ].join('\n');
                })
                .join('\n');

            // prettier-ignore
            return [
                indentedLine(`${variationKey}: {`, 2), 
                formattedContentInner, 
                indentedLine('},', 2)
            ].join('\n');
        })
        .join('\n');
};

const formatInvariants = (invariants: Record<string, any>, tokensName: string) => {
    return Object.entries(invariants)
        .map(([key, value]) => indentedLine(`${keyFormat(key, tokensName)}: ${value};`, 2))
        .join('\n');
};

export const createComponentConfig = (
    componentName: string,
    config: Config,
    coreTokensExport?: string | null,
    breakpointView?: ComponentManifest['breakpointView'],
) => {
    const tokensName = getPlasmaTokensName(componentName, coreTokensExport);
    const defaults = getDefaults(config);
    const variations = getVariations(config);
    const invariants = getInvariants(config);
    const intersections = getIntersections(config);

    // Разделы в порядке перекрытия: инвариант, вариации, пересечения. В css-сборках каскад задаёт порядок в исходнике.
    // Пустой раздел `intersections` не выводится: `mergeConfig` заменяет его целиком.
    // `options` включает порядок движка ядра, который конфиги, написанные вручную, не получают. Список вариаций для
    // сопоставления пересечений по пропсам компонента (`intersectionsByComponentProps`) объявляет базовый конфиг ядра,
    // `mergeConfig` сводит `options` по ключам.
    const sections = [
        [
            indentedLine('options: {', 1),
            indentedLine('invariantsFirst: true,', 2),
            indentedLine('}', 1),
        ],
        [indentedLine('defaults: {', 1), formatDefaults(defaults), indentedLine('}', 1)],
        [indentedLine('invariants: css`', 1), formatInvariants(invariants, tokensName), indentedLine('`', 1)],
        [indentedLine('variations: {', 1), formatVariations(variations, tokensName, breakpointView), indentedLine('}', 1)],
        ...(intersections.length > 0
            ? [[indentedLine('intersections: [', 1), formatIntersections(intersections, tokensName), indentedLine(']', 1)]]
            : []),
    ];
    const configContent = sections.map((lines) => lines.join('\n')).join(',\n');

    // Объект токенов импортируется, только если конфиг на него ссылается: у компонентов без своих стилей
    // (`Popup`, `Portal`, `Overlay` и т. п.) в ядре нет экспорта `<x>Tokens`, и лишний импорт ломает сборку типов.
    const usesTokens = configContent.includes(`\${${tokensName}.`);
    const coreImports = ['css', ...(breakpointView ? [breakpointView.function] : []), ...(usesTokens ? [tokensName] : [])].join(', ');

    return `import { ${coreImports} } from '@salutejs/plasma-new-hope/styled-components';

export const config = {
${configContent},
};
`;
};
