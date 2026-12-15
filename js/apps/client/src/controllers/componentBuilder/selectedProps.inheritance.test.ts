import { describe, expect, it } from 'vitest';
import { Config } from './config';
import { resolveSelectedProps } from './selectedProps';
import type { Meta } from './type';

const meta = (): Meta => ({
    name: 'TextField',
    platform: 'compose',
    description: '',
    sources: {
        api: ['shape', 'height', 'placement'].map((name) => ({
            id: name,
            name,
            type: 'value',
            variations: null,
            platformMappings: { compose: name, web: null, xml: null, ios: null },
        })),
        variations: [
            { id: 'size', name: 'size' },
            { id: 'label', name: 'label' },
        ],
        configs: [
            {
                id: 'normal',
                name: 'normal',
                config: {
                    defaultVariations: [],
                    invariantProps: [],
                    variations: [
                        { id: 'size', styles: [{ id: 's', name: 's', props: [], intersections: null }] },
                        {
                            id: 'label',
                            styles: ['none', 'outer'].map((id) => ({ id, name: id, props: [], intersections: null })),
                        },
                    ],
                    combinations: [
                        {
                            authoredId: 's',
                            styleIDs: ['s', 'none'],
                            props: [
                                { id: 'shape', value: 'round.s' },
                                { id: 'height', value: 40 },
                            ],
                        },
                        {
                            authoredId: 's.outer',
                            styleIDs: ['s', 'outer'],
                            props: [{ id: 'placement', value: 'outer' }],
                        },
                    ],
                },
            },
        ],
    },
});

describe('native style inheritance', () => {
    it('preserves parent shape and height when a placement axis changes without copying stored values', () => {
        const config = new Config(meta());
        const resolved = resolveSelectedProps(config, ['s', 'outer']);
        expect(resolved.get('shape')?.prop.getValue()).toBe('round.s');
        expect(resolved.get('height')?.prop.getValue()).toBe(40);
        expect(resolved.get('placement')?.prop.getValue()).toBe('outer');
        expect(config.getCombinations()[1].props.getList()).toHaveLength(1);
    });

    it('does not infer native inheritance for web styles', () => {
        const source = meta();
        source.platform = 'web';
        expect(resolveSelectedProps(new Config(source), ['s', 'outer']).has('shape')).toBe(false);
    });
});
