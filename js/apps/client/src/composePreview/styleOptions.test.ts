import { describe, expect, it } from 'vitest';
import { parseComposeStyleOptions } from './styleOptions';

describe('Compose API style options', () => {
    it('uses configured enum names and merges overloads without inventing options for free values', () => {
        expect(
            parseComposeStyleOptions([
                {
                    componentName: 'Slider',
                    params: [
                        {
                            id: 'orientation',
                            type: 'value',
                            values: [{ name: 'Horizontal' }, { name: 'Vertical', configName: 'vertical' }],
                        },
                        { id: 'orientation', type: 'value', values: [{ name: 'Horizontal' }] },
                        { id: 'label', type: 'value' },
                        { id: 'size', type: 'dimension' },
                    ],
                },
            ]),
        ).toEqual({ Slider: { orientation: ['Horizontal', 'vertical'] } });
    });
});
