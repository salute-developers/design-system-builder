import assert from 'node:assert/strict';
import { describe, it } from 'node:test';

import type { Parsed } from './import-plasma-component.ts';
import { configurationTemplateFor, variationTemplatesFor } from './variation-templates.ts';
import { buildComponent, buildConfiguration, seedConfigurationName } from './web-adapter-variation-templates.ts';

describe('variationTemplatesFor', () => {
    it('строит шаблон значения с позициями $ базового шаблона, только где константы отличаются', () => {
        const result = variationTemplatesFor(
            '$1 0 0.375rem 0',
            new Map([
                ['xl', '1.813rem 0 0.813rem 0'],
                ['m', '1.375rem 0 0.375rem 0'],
                ['s', '1.0625rem 0px 6px 0'],
            ]),
        );
        assert.deepEqual(result, { templates: { xl: '$1 0 0.813rem 0' }, problems: [] });
    });

    it('разворачивает сокращённую запись отступов под четыре части шаблона', () => {
        const result = variationTemplatesFor('$1 1rem $1 1rem', new Map([['l', '1.0625rem 1.125rem']]));
        assert.deepEqual(result.templates, { l: '$1 1.125rem $1 1.125rem' });
    });

    it('другая форма и разные числа на позициях одного $ — проблемы без шаблона', () => {
        const result = variationTemplatesFor(
            '$1 0 $1',
            new Map([
                ['a', '1rem 0'],
                ['b', '1rem 0 2rem'],
                ['c', 'auto 0 auto'],
            ]),
        );
        assert.deepEqual(result.templates, {});
        assert.equal(result.problems.length, 3);
    });
});

const parsed = (variations: Parsed['variations']): Parsed => ({ defaults: {}, order: Object.keys(variations), variations });

const seeds = (values: Record<string, unknown>, invariants?: unknown[]) =>
    ({ name: 'TextField', appearances: [{ name: 'default', values, ...(invariants ? { invariants } : {}) }] }) as never;

describe('buildComponent', () => {
    const style = { templates: { contentLabelInnerPadding: { contentLabelInnerPadding: '$1 0 0.375rem 0' } } };
    const config = parsed({
        size: {
            xl: [['contentLabelInnerPadding', '1.813rem 0 0.813rem 0']],
            m: [['contentLabelInnerPadding', '1.375rem 0 0.375rem 0']],
        },
        disabled: { true: [['contentLabelInnerPadding', '0 0 1rem 0']] },
    });

    it('заводит шаблон значения, если свойство в сидах задаётся только в стилях этой вариации', () => {
        const result = buildComponent('TextField', style, config, seeds({ size: { xl: [{ prop: 'contentLabelInnerPadding' }], m: [] } }));
        assert.deepEqual(result.variationTemplates, {
            size: { xl: { contentLabelInnerPadding: { contentLabelInnerPadding: '$1 0 0.813rem 0' } } },
        });
        assert.deepEqual(result.warnings, []);
    });

    it('свойство ещё в инвариантах или другой вариации сидов — без шаблонов, с предупреждением', () => {
        const inInvariants = buildComponent(
            'TextField',
            style,
            config,
            seeds({ size: { xl: [{ prop: 'contentLabelInnerPadding' }] } }, [{ prop: 'contentLabelInnerPadding' }]),
        );
        assert.deepEqual(inInvariants.variationTemplates, {});
        assert.match(inInvariants.warnings[0], /инварианты/);
        const inShape = buildComponent(
            'TextField',
            style,
            config,
            seeds({ size: { xl: [{ prop: 'contentLabelInnerPadding' }] }, shape: { pilled: [{ prop: 'contentLabelInnerPadding' }] } }),
        );
        assert.deepEqual(inShape.variationTemplates, {});
        assert.match(inShape.warnings[0], /shape/);
    });

    it('значение без стиля в сидах пропускается с предупреждением', () => {
        const result = buildComponent('TextField', style, config, seeds({ size: { l: [], m: [] } }));
        assert.deepEqual(result.variationTemplates, {});
        assert.match(result.warnings[0], /size\.xl нет среди стилей сидов/);
    });

    it('константы, различающиеся в двух вариациях, не дают шаблонов', () => {
        const twoVariations = parsed({
            size: { xl: [['contentLabelInnerPadding', '1.813rem 0 0.813rem 0']] },
            view: { accent: [['contentLabelInnerPadding', '1rem 0 1rem 0']] },
        });
        const result = buildComponent('TextField', style, twoVariations, seeds({ size: { xl: [] }, view: { accent: [] } }));
        assert.deepEqual(result.variationTemplates, {});
        assert.match(result.warnings[0], /в вариациях size, view/);
    });

});

describe('configurationTemplateFor', () => {
    it('шаблон default, если подстановка значения сида даёт значение sdds-serv', () => {
        assert.deepEqual(configurationTemplateFor('auto 0 $1 auto', 'auto 0 -0.5rem auto', '-8px'), { template: 'auto 0 $1 auto' });
    });

    it('позиция $1 — часть значения sdds-serv, равная значению сида', () => {
        assert.deepEqual(configurationTemplateFor('auto 0 $1 auto', '2.563rem -1.25rem auto auto', '41.008px'), {
            template: '$1 -1.25rem auto auto',
        });
    });

    it('значение сида в нескольких частях — подстановки по числу $1 шаблона, иначе проблема; ни в одной — проблема', () => {
        assert.deepEqual(configurationTemplateFor('$1 1.125rem $1 1.125rem', '1.0625rem 0', '17px'), { template: '$1 0 $1 0' });
        assert.match(configurationTemplateFor('0 $1', '1rem 1rem', '16px').problem!, /нескольких позициях/);
        assert.match(configurationTemplateFor('0 $1', '1rem 2rem', '8px').problem!, /нет среди частей/);
    });
});

describe('buildConfiguration', () => {
    const defaultStyle = {
        templates: {
            indicatorWithoutLabelInner: { indicatorWithoutLabelInner: 'auto 0 $1 auto' },
            padding: { padding: '$1 0' },
        },
    };
    const clear = parsed({
        size: {
            l: [
                ['indicatorWithoutLabelInner', '2.563rem -1.25rem auto auto'],
                ['padding', '1rem 0'],
            ],
            m: [
                ['indicatorWithoutLabelInner', '2.313rem -1.25rem auto auto'],
                ['padding', '0.5rem 0'],
            ],
            s: [
                ['indicatorWithoutLabelInner', '2.063rem -1.125rem auto auto'],
                ['padding', '0.25rem 0'],
            ],
        },
    });
    const appearance = (values: Record<string, unknown>, invariants?: unknown[]) =>
        ({ name: 'clear', values, ...(invariants ? { invariants } : {}) }) as never;

    it('пишет только отличающиеся пары: базовый шаблон по частой форме и шаблоны по значению для остальных', () => {
        const seedsValues = {
            size: {
                l: [{ prop: 'indicatorWithoutLabelInner', value: '41.008' }, { prop: 'padding', value: '16' }],
                m: [{ prop: 'indicatorWithoutLabelInner', value: '37.008' }, { prop: 'padding', value: '8' }],
                s: [{ prop: 'indicatorWithoutLabelInner', value: '33.008' }, { prop: 'padding', value: '4' }],
            },
        };
        const result = buildConfiguration('Range', 'clear', defaultStyle, clear, appearance(seedsValues));
        assert.deepEqual(result.style, {
            templates: { indicatorWithoutLabelInner: { indicatorWithoutLabelInner: '$1 -1.25rem auto auto' } },
            variationTemplates: { size: { s: { indicatorWithoutLabelInner: { indicatorWithoutLabelInner: '$1 -1.125rem auto auto' } } } },
        });
        assert.deepEqual(result.warnings, []);
    });

    it('без отличий от default запись не заводится', () => {
        const same = parsed({ size: { l: [['padding', '1rem 0']] } });
        const result = buildConfiguration('Range', 'clear', defaultStyle, same, appearance({ size: { l: [{ prop: 'padding', value: '16' }] } }));
        assert.equal(result.style, undefined);
    });

    it('свойство в сидах вне вариации sdds-serv и токен в сидах — пропуск с предупреждением', () => {
        const invariant = buildConfiguration('Range', 'clear', defaultStyle, clear, appearance({}, [{ prop: 'indicatorWithoutLabelInner', value: '1' }]));
        assert.match(invariant.warnings.join('\n'), /не только в size/);
        const token = buildConfiguration(
            'Range',
            'clear',
            { templates: { padding: { padding: '$1 0' } } },
            parsed({ size: { l: [['padding', '2rem 1rem']] } }),
            appearance({ size: { l: [{ prop: 'padding', token: 'spacing.m' }] } }),
        );
        assert.match(token.warnings.join('\n'), /токен/);
        assert.equal(token.style, undefined);
    });

    it('составное значение только этой конфигурации: шаблон при числе в сидах, строка в сидах — без шаблона', () => {
        const only = parsed({ size: { l: [['embedIconButtonPadding', '0 0 0.75rem'], ['hintMargin', '-0.688rem -0.5rem']] } });
        const result = buildConfiguration(
            'Range',
            'clear',
            { templates: {} },
            only,
            appearance({
                size: {
                    l: [
                        { prop: 'embedIconButtonPadding', value: '12' },
                        { prop: 'hintMargin', value: '-0.688rem -0.5rem' },
                    ],
                },
            }),
        );
        assert.deepEqual(result.style, { templates: { embedIconButtonPadding: { embedIconButtonPadding: '0 0 $1' } } });
        assert.deepEqual(result.warnings, []);
    });

    it('имя конфигурации сидов по суффиксу конфига sdds-serv', () => {
        assert.equal(seedConfigurationName('hasWrapper'), 'has-wrapper');
        assert.equal(seedConfigurationName('clear'), 'clear');
    });
});
