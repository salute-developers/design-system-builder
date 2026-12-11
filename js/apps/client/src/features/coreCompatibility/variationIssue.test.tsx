import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { Config, type DesignSystem, type Theme } from '../../controllers';
import type { EditorAxisDto } from '../../api/editorContracts';
import type { CoreIssue } from '../../api/coreCompatibilityRepository';
import { ComponentEditor } from '../../pages/components/features/ComponentEditor/ComponentEditor';
import { chipMeta } from '../../pages/components/features/__fixtures__/chipMeta';
import { context, report, variationIssue } from './testFixtures';

const repository = vi.hoisted(() => ({ loadModel: vi.fn(), linkProperty: vi.fn() }));
vi.mock('../../api/componentStructureRepository', () => ({ componentStructureRepository: repository }));
vi.mock('../../pages/components/features/ComponentEditorPreview', () => ({
    ComponentEditorPreview: () => <p data-testid="preview" />,
}));

const axis = (variationId: string, name: string, position: number): EditorAxisDto => ({
    id: `axis-${variationId}`,
    variationId,
    name,
    displayName: null,
    position,
    isColorScheme: false,
    locked: false,
    defaultStyleId: null,
    revision: 1,
    values: [],
});
const config = () => new Config({ ...chipMeta, serverBinding: { componentId: 'button', appearanceId: 'config' } });
const theme = { getTokens: () => [], getRevision: () => 0, getTokenValue: () => undefined } as unknown as Theme;
const designSystem = {
    getComponentData: () => ({ sources: chipMeta.sources }),
    resolveComposeStyleReference: vi.fn(),
} as unknown as DesignSystem;
const show = (item: CoreIssue, search: string) =>
    render(
        <MemoryRouter initialEntries={['/themes/t/components/compose-Chip' + search]}>
            <ComponentEditor
                configs={[config()]}
                designSystem={designSystem}
                theme={theme}
                updated={{}}
                platforms={[]}
                onPlatformSelect={vi.fn()}
                onConfigUpdate={vi.fn()}
                onCompatibilityReload={vi.fn()}
                structure={{ context, run: vi.fn(async () => undefined) }}
                compatibility={{ context, report: report(item), readOnly: true, onRepaired: vi.fn() }}
            />
        </MemoryRouter>,
    );

beforeEach(() => {
    localStorage.clear();
    Object.defineProperty(document, 'fonts', { value: { ready: Promise.resolve() }, configurable: true });
    repository.loadModel.mockResolvedValue({
        appearance: {},
        revision: 1,
        axes: [axis('v-pilled', 'pilled', 0), axis('v-size', 'size', 1), axis('v-view', 'view', 2)],
    });
});
afterEach(cleanup);

it('opens Structure from the problem and highlights the variation row', async () => {
    show(variationIssue, '?section=problems');
    fireEvent.click(screen.getByRole('button', { name: /Перейти к вариации/ }));
    expect(screen.getByRole('tab', { name: 'Структура' })).toHaveAttribute('aria-selected', 'true');
    const row = await screen.findByRole('region', { name: 'Вариация size' });
    expect(row).toHaveAttribute('data-core-invalid', 'true');
    await waitFor(() => expect(row).toHaveFocus());
    expect(screen.getByRole('region', { name: 'Вариация pilled' })).not.toHaveAttribute('data-core-invalid');
});

it('highlights a variation outside configurations in the open configuration when opened by URL', async () => {
    const outside = {
        ...variationIssue,
        issueId: 'variation:v-size:CORE_VARIATION_PROP_CONFLICT',
        location: { ...variationIssue.location, appearanceId: null, appearanceName: null },
    };
    show(outside, `?section=tree&variation=v-size&issueId=${encodeURIComponent(outside.issueId)}`);
    const row = await screen.findByRole('region', { name: 'Вариация size' });
    expect(row).toHaveAttribute('data-core-invalid', 'true');
    await waitFor(() => expect(row).toHaveFocus());
});

it('does not show a variation problem among unavailable assignments', () => {
    show(variationIssue, `?section=style&issueId=${encodeURIComponent(variationIssue.issueId)}`);
    expect(screen.getByRole('tab', { name: 'Стилизация' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.queryByText('Недоступные назначения')).not.toBeInTheDocument();
    expect(document.querySelector('.core-assignment-row')).toBeNull();
    expect(document.querySelector('[data-core-invalid]')).toBeNull();
});
