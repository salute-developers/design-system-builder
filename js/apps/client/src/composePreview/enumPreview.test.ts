import { describe, expect, it } from 'vitest';

import { Config, type Meta, type Theme } from '../controllers';
import { textFieldMeta } from '../controllers/componentBuilder/__fixtures__/textFieldMeta';
import { assembleComposePreviewPayload } from './assembler';
import { createComponentPreviewDraft, projectComponentStyles, type PreviewRendererPlatform } from './draft';

/** Тема без токенов: значения TextField в фикстуре — литералы. */
const theme = { getTokens: () => ({}), getRevision: () => 0 } as unknown as Theme;
const draftOf = (meta: Meta) => meta.sources.configs[0].config;

const assemble = (
    rendererPlatform: PreviewRendererPlatform,
    selections: Record<string, string>,
    edit: (meta: Meta) => void = () => {},
) => {
    const meta = textFieldMeta();
    edit(meta);
    const created = createComponentPreviewDraft({
        config: new Config(meta),
        theme,
        rendererPlatform,
        previewMetadata: { componentId: 'TextField', storyId: 'Default' },
        args: {},
        variationSelections: selections,
        themeMode: 'dark',
        themeValuePlatform: rendererPlatform === 'WEB' ? 'web' : 'android',
        surface: { width: 360, height: 160, background: 'dark.background.default.primary' },
    });
    if (!created.ok) throw new Error(JSON.stringify(created.diagnostics));
    const result = assembleComposePreviewPayload(created.draft);
    if (!result.ok) throw new Error(JSON.stringify(result.diagnostics));
    return result.payload.component.properties;
};

describe('превью: рантайм-проп enum', () => {
    it('web получает значение пересечения строкой-литералом, а не ссылкой на токен', () => {
        const properties = assemble('WEB', { size: 's-xs', labelPlacement: 'l-outer' });
        expect(properties.labelPlacement).toEqual({ base: { type: 'literal', value: 'none' } });
        expect(properties.height).toEqual({ base: { type: 'literal', value: 500 } });
    });

    it('накладывает инвариант первым: пересечение его перекрывает', () => {
        const properties = assemble('WEB', { size: 's-xs', labelPlacement: 'l-outer' }, (meta) =>
            draftOf(meta).invariantProps.push({ id: 'labelPlacement', value: 'outer' }, { id: 'height', value: '40' }),
        );
        expect(properties.labelPlacement).toEqual({ base: { type: 'literal', value: 'none' } });
        expect(properties.height).toEqual({ base: { type: 'literal', value: 500 } });
    });

    it('отбрасывает недопустимое значение до сведения', () => {
        const properties = assemble(
            'WEB',
            { size: 's-xs', labelPlacement: 'l-outer' },
            (meta) => (draftOf(meta).combinations![0].props[0].value = 'hidden'),
        );
        expect(properties.labelPlacement).toEqual({ base: { type: 'literal', value: 'inner' } });
    });

    it('отбрасывает литерал из списка с поправкой от прежнего типа: действует значение слабее', () => {
        const properties = assemble('WEB', { size: 's-xs', labelPlacement: 'l-outer' }, (meta) => {
            const combination = draftOf(meta).combinations![0].props[0];
            combination.value = 'none';
            combination.adjustment = '1';
        });
        expect(properties.labelPlacement).toEqual({ base: { type: 'literal', value: 'inner' } });
    });

    it('payload Compose не получает свойство enum', () => {
        const properties = assemble('COMPOSE', { size: 's-xs', labelPlacement: 'l-outer' });
        expect(properties).not.toHaveProperty('labelPlacement');
        expect(properties.height).toEqual({ base: { type: 'literal', value: 500 } });
    });

    it('стили связанного компонента отдают enum значением и без недопустимых значений', () => {
        const meta = textFieldMeta();
        draftOf(meta).invariantProps.push({ id: 'labelPlacement', value: 'legacy' });
        const styles = projectComponentStyles(new Config(meta));
        const xs = styles.find((style) => style.id === 'TextField/size/xs')!;
        expect(xs.properties.find((item) => item.id === 'labelPlacement')).toMatchObject({
            type: 'enum',
            value: 'inner',
        });
        const invariant = styles.find((style) => style.invariant)!;
        expect(invariant.properties.find((item) => item.id === 'labelPlacement')).toBeUndefined();
    });
});
