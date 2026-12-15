import { describe, expect, it } from 'vitest';
import { textFieldMeta } from './__fixtures__/textFieldMeta';
import { Config, EnumProp, resolveSelectedProps, variationOrder } from './index';
import { combinationKey } from './selectedProps';
import type { Meta } from './type';

const configOf = (edit: (meta: Meta) => void = () => {}) => {
    const meta = textFieldMeta();
    edit(meta);
    return new Config(meta);
};
const draft = (meta: Meta) => meta.sources.configs[0].config;
const valueOf = (config: Config, styleIDs: string[], id: string, invariant = true) =>
    resolveSelectedProps(config, styleIDs, { invariant }).get(id)?.prop.getValue();

describe('порядок перекрытия resolveSelectedProps', () => {
    it('ставит последней вариацию с ролью цветовой схемы, а не вариацию с именем view', () => {
        const config = configOf();
        expect(variationOrder(config).map((item) => item.getName())).toEqual([
            'size',
            'labelPlacement',
            'view',
            'tone',
        ]);
        expect(valueOf(config, ['t-default', 'w-default'], 'background')).toBe('tone.default');
    });

    it('без данных о роли узнаёт цветовую схему по имени view', () => {
        const config = configOf((meta) => delete draft(meta).colorSchemeVariationID);
        expect(variationOrder(config).at(-1)?.getName()).toBe('view');
        expect(valueOf(config, ['t-default', 'w-default'], 'background')).toBe('view.default');
    });

    it('без назначенной роли (null) тоже узнаёт цветовую схему по имени view', () => {
        const config = configOf((meta) => (draft(meta).colorSchemeVariationID = null));
        expect(variationOrder(config).at(-1)?.getName()).toBe('view');
    });

    it('накладывает инвариант первым, стили поверх него, пересечение поверх стилей', () => {
        const config = configOf((meta) => draft(meta).invariantProps.push({ id: 'height', value: '40' }));
        expect(valueOf(config, [], 'height')).toBe('40');
        expect(valueOf(config, ['s-xs'], 'height')).toBe('32');
        expect(valueOf(config, ['s-xs'], 'height', false)).toBe('32');
        expect(valueOf(config, ['s-xs', 'l-outer'], 'height')).toBe('500');
        expect(resolveSelectedProps(config, ['s-xs']).get('height')?.from.kind).toBe('style');
        expect(resolveSelectedProps(config, []).get('height')?.from.kind).toBe('invariant');
    });

    it('упорядочивает пересечения равной длины по ключу членов, а не по порядку хранения', () => {
        const config = configOf((meta) => {
            draft(meta).combinations = [
                { styleIDs: ['s-xs', 'w-default'], props: [{ id: 'height', value: '1' }] },
                { styleIDs: ['l-outer', 's-xs'], props: [{ id: 'height', value: '2' }] },
            ];
        });
        expect(combinationKey(config, ['s-xs', 'w-default'])).toBe('size=xs|view=default');
        expect(combinationKey(config, ['l-outer', 's-xs'])).toBe('labelPlacement=outer|size=xs');
        // `size=xs|view=default` больше `labelPlacement=outer|size=xs`: применяется позже и перекрывает.
        expect(valueOf(config, ['s-xs', 'l-outer', 'w-default'], 'height')).toBe('1');
        const reversed = configOf((meta) => {
            draft(meta).combinations = [
                { styleIDs: ['l-outer', 's-xs'], props: [{ id: 'height', value: '2' }] },
                { styleIDs: ['s-xs', 'w-default'], props: [{ id: 'height', value: '1' }] },
            ];
        });
        expect(valueOf(reversed, ['s-xs', 'l-outer', 'w-default'], 'height')).toBe('1');
    });

    it('сравнивает ключи по кодовым единицам, без учёта локали', () => {
        const config = configOf((meta) => {
            const size = draft(meta).variations.find((item) => item.id === 'v-size')!;
            size.styles!.push({ id: 's-XL', name: 'XL', intersections: null, props: [] });
            draft(meta).combinations = [
                { styleIDs: ['s-XL', 'w-default'], props: [{ id: 'height', value: 'upper' }] },
                { styleIDs: ['s-xs', 'w-default'], props: [{ id: 'height', value: 'lower' }] },
            ];
        });
        // `size=XL` < `size=xs` по кодовым единицам (`X` < `x`), хотя localeCompare дал бы обратное.
        expect(combinationKey(config, ['s-XL', 'w-default']) < combinationKey(config, ['s-xs', 'w-default'])).toBe(
            true,
        );
    });

    it('загружает значение enum моделью EnumProp и сводит его на пересечении', () => {
        const config = configOf();
        const own = config.getCombinations()[0].props.getProp('labelPlacement');
        expect(own).toBeInstanceOf(EnumProp);
        expect((own as EnumProp).getValues()).toEqual(['none', 'outer', 'inner']);
        expect(valueOf(config, ['s-xs'], 'labelPlacement')).toBe('inner');
        expect(valueOf(config, ['s-xs', 'l-outer'], 'labelPlacement')).toBe('none');
    });

    it('отбрасывает недопустимое значение enum до сведения', () => {
        const config = configOf((meta) => {
            draft(meta).combinations![0].props[0].value = 'hidden';
            draft(meta).invariantProps.push({ id: 'labelPlacement', value: 'legacy' });
        });
        // Пересечение и инвариант с недопустимым значением не перекрывают допустимое значение стиля.
        expect(valueOf(config, ['s-xs', 'l-outer'], 'labelPlacement')).toBe('inner');
        expect(valueOf(config, [], 'labelPlacement')).toBeUndefined();
    });
});
