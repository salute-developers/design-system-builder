import { describe, expect, it } from 'vitest';
import { Config, resolveSelectedProps } from './index';
import { chipMeta } from '../../pages/components/features/__fixtures__/chipMeta';
import type { Meta } from './type';

describe('состояния пересечения', () => {
    it('наследует базовое значение и состояния независимо, не меняя исходный стиль', () => {
        const meta = structuredClone(chipMeta) as Meta;
        const config = meta.sources.configs[0].config;
        const base = config.variations.find((x) => x.id === 'v-size')!.styles!.find((x) => x.id === 's-m')!;
        base.props!.find((x) => x.id === 'height')!.states = [{ state: ['pressed'], value: '31' }];
        config.combinations = [
            {
                styleIDs: ['s-m', 'v-default'],
                props: [{ id: 'height', states: [{ state: ['hovered'], value: '55' }] }],
            },
        ];
        const model = new Config(meta);
        const own = model.getCombinations()[0].props.getProp('height')!;
        const original = model.getStyleByVariation('v-size', 's-m')!.getProps().getProp('height')!;
        const prop = resolveSelectedProps(model, ['s-m', 'v-default']).get('height')!.prop;
        expect(prop.getValue()).toBe(original.getValue());
        expect(prop.getStates()).toEqual([
            { state: ['pressed'], value: '31' },
            { state: ['hovered'], value: '55' },
        ]);
        expect(original.getStates()).toEqual([{ state: ['pressed'], value: '31' }]);
        own.setValue('60');
        expect(resolveSelectedProps(model, ['s-m', 'v-default']).get('height')!.prop.getValue()).toBe('60');
        expect(resolveSelectedProps(model, ['s-m']).get('height')!.prop.getStates()).toEqual(original.getStates());
    });
    it('накладывает инвариант первым: база пересечения перекрывает его, наборы состояний сливаются', () => {
        const meta = structuredClone(chipMeta) as Meta;
        const config = meta.sources.configs[0].config;
        config.invariantProps!.push({ id: 'height', value: '20', states: [{ state: ['hovered'], value: '21' }] });
        config.variations.find((x) => x.id === 'v-size')!.styles!.find((x) => x.id === 's-m')!.props = [];
        config.combinations = [
            {
                styleIDs: ['s-m', 'v-default'],
                props: [{ id: 'height', states: [{ state: ['pressed'], value: '55' }] }],
            },
        ];
        const model = new Config(meta);
        const resolve = () => resolveSelectedProps(model, ['s-m', 'v-default']).get('height')!;
        // У пересечения нет базы: база остаётся от инварианта, состояния сливаются.
        expect(resolve().from.kind).toBe('invariant');
        expect(resolve().prop.getValue()).toBe('20');
        expect(resolve().prop.getStates()).toHaveLength(2);
        expect(resolve().prop.getStates()).toContainEqual({ state: ['hovered'], value: '21' });
        expect(resolve().prop.getStates()).toContainEqual({ state: ['pressed'], value: '55' });
        expect(resolve().stateSources.get('hovered')?.kind).toBe('invariant');
        expect(resolve().stateSources.get('pressed')?.kind).toBe('combination');
        const own = model.getCombinations()[0].props.getProp('height')!;
        own.setValue('60');
        // База пересечения перекрывает инвариант, его состояния остаются.
        expect(resolve().from.kind).toBe('combination');
        expect(resolve().prop.getValue()).toBe('60');
        expect(resolve().stateSources.get('hovered')?.kind).toBe('invariant');
        const editable = resolveSelectedProps(model, ['s-m', 'v-default'], { invariant: false }).get('height')!;
        expect(editable.prop.getValue()).toBe('60');
        expect(editable.prop.getStates()).toEqual([{ state: ['pressed'], value: '55' }]);
        expect(model.getInvariants().getProp('height')!.getValue()).toBe('20');
    });

    it('сливает состояния инварианта и стиля; база — от стиля; без инварианта остаются только состояния стиля', () => {
        const meta = structuredClone(chipMeta) as Meta;
        const config = meta.sources.configs[0].config;
        config.invariantProps!.push({ id: 'height', value: '20', states: [{ state: ['hovered'], value: '21' }] });
        const style = config.variations.find((x) => x.id === 'v-size')!.styles!.find((x) => x.id === 's-m')!;
        style.props!.find((x) => x.id === 'height')!.states = [{ state: ['pressed'], value: '31' }];
        const model = new Config(meta);
        const styleValue = model.getStyleByVariation('v-size', 's-m')!.getProps().getProp('height')!.getValue();
        const resolved = resolveSelectedProps(model, ['s-m']).get('height')!;
        expect(resolved.prop.getValue()).toBe(styleValue);
        expect(resolved.from.kind).toBe('style');
        expect(resolved.prop.getStates()).toHaveLength(2);
        expect(resolved.stateSources.get('hovered')?.kind).toBe('invariant');
        expect(resolved.stateSources.get('pressed')?.kind).toBe('style');
        const editable = resolveSelectedProps(model, ['s-m'], { invariant: false }).get('height')!;
        expect(editable.prop.getStates()).toEqual([{ state: ['pressed'], value: '31' }]);
        expect(editable.stateSources.has('hovered')).toBe(false);
    });

    it('стиль с базой без состояний заменяет свойство инварианта целиком', () => {
        const meta = structuredClone(chipMeta) as Meta;
        const config = meta.sources.configs[0].config;
        config.invariantProps!.push({ id: 'height', value: '20', states: [{ state: ['hovered'], value: '21' }] });
        const model = new Config(meta);
        const styleProp = model.getStyleByVariation('v-size', 's-m')!.getProps().getProp('height')!;
        expect(styleProp.getStates() ?? []).toHaveLength(0);
        const resolved = resolveSelectedProps(model, ['s-m']).get('height')!;
        expect(resolved.prop.getValue()).toBe(styleProp.getValue());
        expect(resolved.prop.getStates() ?? []).toHaveLength(0);
        expect(resolved.stateSources.size).toBe(0);
    });
});
