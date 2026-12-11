import type { ComponentAPI, Meta } from '../type';

const api = (
    id: string,
    name: string,
    type: ComponentAPI['type'],
    variations: string[] | null,
    extra: Partial<ComponentAPI> = {},
): ComponentAPI => ({
    id,
    name,
    type,
    variations,
    platformMappings: { xml: null, compose: type === 'enum' ? null : name, ios: null, web: [{ name }] },
    ...extra,
});

const style = (id: string, name: string, props: { id: string; value: string }[] = []) => ({
    id,
    name,
    intersections: null,
    props,
});

/**
 * TextField с рантайм-пропом `labelPlacement` (`enum`) и одноимённой вариацией. Цветовая схема назначена ролью
 * вариации `tone`, а не по имени: вариация `view` здесь обычная. Пересечение `size: xs` + `labelPlacement: outer`
 * задаёт `labelPlacement: none` и `height: 500` — пример из постановки.
 */
export const textFieldMeta = (): Meta => ({
    name: 'TextField',
    description: 'TextField',
    platform: 'web',
    sources: {
        api: [
            api('height', 'height', 'dimension', ['size']),
            api('background', 'background', 'color', ['tone']),
            api('labelPlacement', 'labelPlacement', 'enum', ['labelPlacement'], {
                values: ['none', 'outer', 'inner'],
                defaultValue: 'outer',
            }),
        ],
        variations: [
            { id: 'v-tone', name: 'tone' },
            { id: 'v-size', name: 'size' },
            { id: 'v-label', name: 'labelPlacement' },
            { id: 'v-view', name: 'view' },
        ],
        configs: [
            {
                id: 'a-default',
                name: 'default',
                config: {
                    colorSchemeVariationID: 'v-tone',
                    defaultVariations: [
                        { variationID: 'v-size', styleID: 's-m' },
                        { variationID: 'v-label', styleID: 'l-outer' },
                    ],
                    invariantProps: [],
                    variations: [
                        {
                            id: 'v-tone',
                            styles: [style('t-default', 'default', [{ id: 'background', value: 'tone.default' }])],
                        },
                        {
                            id: 'v-size',
                            styles: [
                                style('s-xs', 'xs', [
                                    { id: 'height', value: '32' },
                                    { id: 'labelPlacement', value: 'inner' },
                                ]),
                                style('s-m', 'm', [{ id: 'height', value: '40' }]),
                            ],
                        },
                        { id: 'v-label', styles: [style('l-outer', 'outer'), style('l-inner', 'inner')] },
                        {
                            id: 'v-view',
                            styles: [style('w-default', 'default', [{ id: 'background', value: 'view.default' }])],
                        },
                    ],
                    combinations: [
                        {
                            styleIDs: ['s-xs', 'l-outer'],
                            props: [
                                { id: 'labelPlacement', value: 'none' },
                                { id: 'height', value: '500' },
                            ],
                        },
                    ],
                },
            },
        ],
    },
    serverBinding: { componentId: 'c-text-field', appearanceId: 'a-default' },
});
