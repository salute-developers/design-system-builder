import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { Config, type Meta } from '../../../../controllers';
import { textFieldMeta } from '../../../../controllers/componentBuilder/__fixtures__/textFieldMeta';
import { InspectorSections } from './InspectorSections';

const tokens = { colors: [], shapes: [], shadows: [], typography: [], resolveColor: () => undefined };

const renderSections = (selection: Record<string, string>, edit: (meta: Meta) => void = () => {}) => {
    const meta = textFieldMeta();
    edit(meta);
    const config = new Config(meta);
    const onCombinationChange = vi.fn();
    const onConfigUpdate = vi.fn();
    const view = render(
        <InspectorSections
            config={config}
            api={meta.sources.api}
            selection={selection}
            tokens={tokens}
            updated={{}}
            onConfigUpdate={onConfigUpdate}
            onCombinationChange={onCombinationChange}
        />,
    );
    // Группа «Поведение» по умолчанию свёрнута и показывает только заполненные строки.
    fireEvent.click(screen.getByRole('button', { name: 'Поведение' }));
    const filter = screen.queryByRole('button', { name: 'Фильтр Поведение' });
    if (filter?.getAttribute('aria-pressed') === 'true') fireEvent.click(filter);
    return { ...view, config, onCombinationChange, onConfigUpdate };
};
const select = () => screen.getByRole('combobox', { name: 'Label placement' }) as HTMLSelectElement;
const row = (container: HTMLElement) => container.querySelector('[data-property="labelPlacement"]')!;

describe('контрол рантайм-пропа', () => {
    afterEach(cleanup);

    it('показывает пустой список в группе «Поведение» с подсказкой применяемого значения', () => {
        const { container } = renderSections({ size: 's-m' });
        expect(select().value).toBe('');
        expect([...select().options].map((option) => option.value)).toEqual(['', 'none', 'outer', 'inner']);
        expect(row(container).querySelector('.component-enum-control')?.getAttribute('data-tooltip')).toBe(
            'Применится: outer',
        );
    });

    it('не показывает меню состояний и пикер токенов', () => {
        const { container } = renderSections({ size: 's-xs' });
        expect(screen.queryByRole('button', { name: 'Добавить состояние: Label placement' })).toBeNull();
        expect(row(container).querySelector('input')).toBeNull();
    });

    it('записывает выбор в значение стиля и сбрасывает его пустым выбором', () => {
        const { config, onConfigUpdate } = renderSections({ size: 's-xs' });
        const props = () => config.getStyleByVariation('v-size', 's-xs')!.getProps();
        fireEvent.change(select(), { target: { value: 'outer' } });
        expect(props().getProp('labelPlacement')?.getValue()).toBe('outer');
        fireEvent.change(select(), { target: { value: '' } });
        expect(props().getProp('labelPlacement')).toBeUndefined();
        expect(onConfigUpdate).toHaveBeenCalledTimes(2);
    });

    it('записывает выбор в инвариант', () => {
        const { config } = renderSections({});
        fireEvent.change(select(), { target: { value: 'inner' } });
        expect(config.getInvariants().getProp('labelPlacement')?.getValue()).toBe('inner');
    });

    it('перекрывает унаследованное значение выбором, который записывается в пересечение', () => {
        const { container, onCombinationChange } = renderSections({ size: 's-xs', labelPlacement: 'l-inner' });
        expect(row(container).classList.contains('is-inherited')).toBe(true);
        expect(select().value).toBe('inner');
        expect(select().disabled).toBe(false);
        fireEvent.change(select(), { target: { value: 'none' } });
        expect(onCombinationChange).toHaveBeenCalledWith('labelPlacement', 'none');
    });

    it('сбрасывает собственное значение пересечения', () => {
        const { onCombinationChange } = renderSections({ size: 's-xs', labelPlacement: 'l-outer' });
        expect(select().value).toBe('none');
        fireEvent.click(screen.getByRole('button', { name: 'Очистить значение: Label placement' }));
        expect(onCombinationChange).toHaveBeenCalledWith('labelPlacement', null);
    });

    it('помечает недопустимое сохранённое значение и позволяет выбрать допустимое', () => {
        const { container, onCombinationChange } = renderSections(
            { size: 's-xs', labelPlacement: 'l-outer' },
            (meta) => (meta.sources.configs[0].config.combinations![0].props[0].value = 'hidden'),
        );
        const control = row(container).querySelector('.component-enum-control')!;
        expect(control.getAttribute('data-enum-invalid')).toBe('true');
        expect(control.getAttribute('data-tooltip')).toBe('Значение «hidden» не входит в список допустимых');
        expect(select().value).toBe('hidden');
        fireEvent.change(select(), { target: { value: 'outer' } });
        expect(onCombinationChange).toHaveBeenCalledWith('labelPlacement', 'outer');
    });

    it('не помечает значение стиля, заданное и на инварианте: стиль перекрывает инвариант', () => {
        const { container } = renderSections({ size: 's-xs' }, (meta) =>
            meta.sources.configs[0].config.invariantProps.push({ id: 'labelPlacement', value: 'outer' }),
        );
        expect(container.querySelector('.component-property-overridden')).toBeNull();
        expect(select().value).toBe('inner');
    });
});

describe('предупреждение о пересечении в превью', () => {
    afterEach(cleanup);

    it('показывает значок предупреждения с подсказкой у строки стиля и не показывает у явного пересечения', () => {
        const { container } = renderSections({ size: 's-xs' });
        const warning = row(container).querySelector('.core-property-deprecated');
        expect(warning).not.toBeNull();
        expect(warning?.classList.contains('is-blocking')).toBe(false);
        expect(warning?.getAttribute('aria-label')).toMatch(
            /^В превью none из пересечения size: xs · labelPlacement: outer \(outer - по умолчанию\)$/,
        );
        expect(row(container).getAttribute('data-preview-warning')).toBe('true');
        cleanup();
        const explicit = renderSections({ size: 's-xs', labelPlacement: 'l-outer' });
        expect(row(explicit.container).querySelector('.core-property-deprecated')).toBeNull();
    });
});
