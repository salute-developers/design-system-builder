import { describe, expect, it } from 'vitest';
import { Config, EnumProp, type Meta } from '../../../../controllers';
import { textFieldMeta } from '../../../../controllers/componentBuilder/__fixtures__/textFieldMeta';
import type { Config } from '../../../../controllers';
import { collectProperties, previewDefaultStyles } from './inspectorModel';

/** Имя стиля, который превью берёт для невыбранной вариации [name]. */
const previewDefaultStyleName = (config: Config, name: string) => {
    const styleID = previewDefaultStyles(config)[name];
    const variation = config.getVariations().find((item) => item.getName() === name);
    return typeof styleID === 'string' ? variation?.getStyle(styleID)?.getName() : undefined;
};

const configOf = (edit: (meta: Meta) => void = () => {}) => {
    const meta = textFieldMeta();
    edit(meta);
    return { config: new Config(meta), api: meta.sources.api };
};
const draft = (meta: Meta) => meta.sources.configs[0].config;
const row = (rows: ReturnType<typeof collectProperties>, id: string) => rows.find((item) => item.prop.getID() === id);

describe('инспектор: инвариант под стилями и пересечениями', () => {
    it('показывает значение стиля без пометки, когда инвариант задаёт то же свойство', () => {
        const { config, api } = configOf((meta) => draft(meta).invariantProps.push({ id: 'height', value: '30' }));
        const height = row(collectProperties(config, { size: 's-xs' }, api), 'height')!;
        expect(height.prop.getValue()).toBe('32');
        expect(height.isSet).toBe(true);
        expect(height).not.toHaveProperty('overriddenByInvariant');
    });

    it('не показывает в пересечении свойство, заданное только инвариантом', () => {
        const { config, api } = configOf((meta) => draft(meta).invariantProps.push({ id: 'background', value: 'x' }));
        const combination = row(
            collectProperties(config, { size: 's-m', labelPlacement: 'l-outer' }, api),
            'background',
        );
        expect(combination?.isSet).toBe(false);
        expect(combination?.inheritedFrom).toBeUndefined();
        const invariant = row(collectProperties(config, {}, api), 'background')!;
        expect(invariant.isSet).toBe(true);
        expect(invariant.previewWarning).toBeUndefined();
    });
});

describe('инспектор: рантайм-проп в группе «Поведение»', () => {
    it('строит пустую строку enum в группе «Поведение» с подсказкой одноимённой вариации', () => {
        const { config, api } = configOf();
        const empty = row(collectProperties(config, { size: 's-m' }, api), 'labelPlacement')!;
        expect(empty.section).toBe('Additional');
        expect(empty.isSet).toBe(false);
        expect(empty.prop).toBeInstanceOf(EnumProp);
        // Выбран только `size: m`: у вариации `labelPlacement` действует стиль по умолчанию `outer`.
        expect(empty.appliedValue).toBe('outer');
        const inner = row(collectProperties(config, { size: 's-m', labelPlacement: 'l-inner' }, api), 'labelPlacement');
        expect(inner?.appliedValue).toBe('inner');
    });

    it('без одноимённой вариации подсказывает значение по умолчанию из меты', () => {
        const { config, api } = configOf((meta) => {
            draft(meta).variations = draft(meta).variations.filter((item) => item.id !== 'v-label');
            draft(meta).defaultVariations = [];
            draft(meta).combinations = [];
        });
        expect(row(collectProperties(config, { size: 's-m' }, api), 'labelPlacement')?.appliedValue).toBe('outer');
    });

    it('ищет одноимённую вариацию по имени в оформлении, а не по каталожному', () => {
        const { config, api } = configOf((meta) => {
            const label = draft(meta).variations.find((item) => item.id === 'v-label')!;
            label.name = 'placement';
        });
        // Пакет получит проп `placement`, а ядро читает `labelPlacement`: стиль `inner` не применится.
        const renamed = row(collectProperties(config, { size: 's-m', placement: 'l-inner' }, api), 'labelPlacement');
        expect(renamed?.isSet).toBe(false);
        expect(renamed?.appliedValue).toBe('outer');
    });

    it('показывает унаследованное значение enum на пересечении как унаследованное', () => {
        const { config, api } = configOf();
        const inherited = row(
            collectProperties(config, { size: 's-xs', labelPlacement: 'l-inner' }, api),
            'labelPlacement',
        )!;
        expect(inherited.prop.getValue()).toBe('inner');
        expect(inherited.isSet).toBe(false);
        expect(inherited.inheritedFrom).toBe('size: xs');
        const own = row(collectProperties(config, { size: 's-xs', labelPlacement: 'l-outer' }, api), 'labelPlacement')!;
        expect(own.prop.getValue()).toBe('none');
        expect(own.isSet).toBe(true);
        expect(own.appliedValue).toBe('none');
    });

    it('показывает недопустимое значение пересечения заданным, а применённым — допустимое', () => {
        const { config, api } = configOf((meta) => (draft(meta).combinations![0].props[0].value = 'hidden'));
        const own = row(collectProperties(config, { size: 's-xs', labelPlacement: 'l-outer' }, api), 'labelPlacement')!;
        expect(own.prop.getValue()).toBe('hidden');
        expect(own.isSet).toBe(true);
        expect((own.prop as EnumProp).isInvalid()).toBe(true);
        expect(own.appliedValue).toBe('inner');
    });

    it('показывает литерал из списка с поправкой заданным и помеченным, применённым — значение слабее', () => {
        const { config, api } = configOf((meta) => {
            const combination = draft(meta).combinations![0].props[0];
            combination.value = 'none';
            combination.adjustment = '1';
        });
        const own = row(collectProperties(config, { size: 's-xs', labelPlacement: 'l-outer' }, api), 'labelPlacement')!;
        expect(own.prop.getValue()).toBe('none');
        expect(own.isSet).toBe(true);
        expect((own.prop as EnumProp).hasExtras()).toBe(true);
        expect((own.prop as EnumProp).isInvalid()).toBe(true);
        expect(own.appliedValue).toBe('inner');
    });

    it('запись только с состояниями от прежнего типа не участвует в сведении и видна для замены', () => {
        const { config, api } = configOf((meta) => {
            const combination = draft(meta).combinations![0].props[0];
            delete combination.value;
            combination.states = [{ state: ['hovered'], value: 'outer' }];
        });
        const own = row(collectProperties(config, { size: 's-xs', labelPlacement: 'l-outer' }, api), 'labelPlacement')!;
        expect(own.isSet).toBe(true);
        expect((own.prop as EnumProp).isInvalid()).toBe(true);
        expect(own.appliedValue).toBe('inner');
    });
});

describe('инспектор: предупреждение о пересечении в превью', () => {
    it('выбран только size: xs — строки показывают значения стиля и предупреждают о пересечении со стилем по умолчанию', () => {
        const { config, api } = configOf();
        const rows = collectProperties(config, { size: 's-xs' }, api);
        const height = row(rows, 'height')!;
        expect(height.prop.getValue()).toBe('32');
        expect(height.previewWarning).toBe(
            'В превью 500px из пересечения size: xs · labelPlacement: outer (outer - по умолчанию)',
        );
        const label = row(rows, 'labelPlacement')!;
        expect(label.prop.getValue()).toBe('inner');
        expect(label.previewWarning).toMatch(
            /^В превью none из пересечения size: xs · labelPlacement: outer \(outer - по умолчанию\)$/,
        );
        expect(label.appliedValue).toBe('none');
    });

    it('явно выбранное пересечение не помечается', () => {
        const { config, api } = configOf();
        const rows = collectProperties(config, { size: 's-xs', labelPlacement: 'l-outer' }, api);
        expect(row(rows, 'height')?.prop.getValue()).toBe('500');
        expect(row(rows, 'height')?.previewWarning).toBeUndefined();
        expect(row(rows, 'labelPlacement')?.previewWarning).toBeUndefined();
    });

    it('равное значение не помечается', () => {
        const { config, api } = configOf((meta) => (draft(meta).combinations![0].props[1].value = '32'));
        expect(row(collectProperties(config, { size: 's-xs' }, api), 'height')?.previewWarning).toBeUndefined();
    });

    it('пустая строка получает предупреждение', () => {
        const { config, api } = configOf((meta) => {
            const xs = draft(meta).variations[1].styles[0];
            xs.props = xs.props.filter((prop) => prop.id !== 'labelPlacement');
        });
        const label = row(collectProperties(config, { size: 's-xs' }, api), 'labelPlacement')!;
        expect(label.isSet).toBe(false);
        expect(label.previewWarning).toMatch(/^В превью none из пересечения/);
    });

    it('пересечение перекрывает и инвариант: строка стиля помечается', () => {
        const { config, api } = configOf((meta) => draft(meta).invariantProps.push({ id: 'height', value: '40' }));
        expect(row(collectProperties(config, { size: 's-xs' }, api), 'height')?.previewWarning).toBe(
            'В превью 500px из пересечения size: xs · labelPlacement: outer (outer - по умолчанию)',
        );
    });

    it('строка инварианта: значение из стиля по умолчанию', () => {
        const { config, api } = configOf((meta) => draft(meta).invariantProps.push({ id: 'height', value: '30' }));
        const height = row(collectProperties(config, {}, api), 'height')!;
        expect(height.prop.getValue()).toBe('30');
        expect(height.previewWarning).toBe('В превью 40px из стиля size: m (по умолчанию)');
    });

    it('строка инварианта: значение из пересечения стилей по умолчанию', () => {
        const { config, api } = configOf((meta) => {
            draft(meta).invariantProps.push({ id: 'height', value: '30' });
            draft(meta).defaultVariations = [
                { variationID: 'v-size', styleID: 's-xs' },
                { variationID: 'v-label', styleID: 'l-outer' },
            ];
        });
        expect(row(collectProperties(config, {}, api), 'height')?.previewWarning).toBe(
            'В превью 500px из пересечения size: xs · labelPlacement: outer (xs, outer - по умолчанию)',
        );
    });

    it('строка инварианта с тем же значением, что в превью, не помечается', () => {
        const { config, api } = configOf((meta) => draft(meta).invariantProps.push({ id: 'height', value: '40' }));
        expect(row(collectProperties(config, {}, api), 'height')?.previewWarning).toBeUndefined();
    });

    it('пустые строки инварианта не помечаются', () => {
        const { config, api } = configOf((meta) => {
            draft(meta).defaultVariations = [
                { variationID: 'v-size', styleID: 's-xs' },
                { variationID: 'v-label', styleID: 'l-outer' },
            ];
        });
        expect(collectProperties(config, {}, api).some((item) => item.previewWarning)).toBe(false);
    });
});

describe('инспектор: подпись невыбранной вариации', () => {
    it('называет стиль, который превью берёт для вариации, иначе «Не выбрано»', () => {
        const { config } = configOf();
        expect(previewDefaultStyleName(config, 'labelPlacement')).toBe('outer');
        expect(previewDefaultStyleName(config, 'view')).toBeUndefined();
        const removed = configOf((meta) => (draft(meta).defaultVariations[1].styleID = 'l-removed')).config;
        expect(previewDefaultStyleName(removed, 'labelPlacement')).toBeUndefined();
    });

    it('у Compose-компонента без стиля по умолчанию называет первый стиль', () => {
        const { config } = configOf((meta) => (meta.platform = 'compose'));
        expect(previewDefaultStyleName(config, 'view')).toBe('default');
    });
});
