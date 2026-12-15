import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, expect, it, vi } from 'vitest';
import { ComponentProblems } from './ComponentProblems';
import { issueEditorHref, issueMatchesSource } from './model';
import { issue, variationIssue } from './testFixtures';
const Location = () => {
    const l = useLocation();
    return (
        <p data-testid="location">
            {l.pathname}
            {l.search}
        </p>
    );
};
afterEach(cleanup);
it('opens the precise configuration and retains historical version, without repair controls', () => {
    render(
        <MemoryRouter initialEntries={['/themes/t/components/compose-Button?versionId=history&section=problems']}>
            <ComponentProblems issues={[issue]} retry={vi.fn()} />
            <Location />
        </MemoryRouter>,
    );
    expect(screen.queryByText('Удалить назначение')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Перейти к свойству/ }));
    const location = screen.getByTestId('location').textContent!;
    expect(location).toContain('configuration=appearance');
    expect(location).toContain('versionId=history');
    expect(location).toContain('section=style');
    expect(location).toContain('issueId=variation');
});
it('distinguishes base, one style and exact intersections', () => {
    expect(issueMatchesSource(issue, { kind: 'invariant' })).toBe(false);
    expect(issueMatchesSource(issue, { kind: 'combination', styleIDs: ['accent', 'large'], label: '' })).toBe(true);
    expect(issueMatchesSource(issue, { kind: 'combination', styleIDs: ['large'], label: '' })).toBe(false);
});
it('keeps native/component issues in validation and links missing Core to settings', () => {
    expect(
        issueEditorHref(
            { ...issue, location: { ...issue.location, platform: 'ios' } },
            '/projects/p/design-systems/d/themes/t',
            '?versionId=v',
        ),
    ).toContain('/validation?');
    expect(
        issueEditorHref({ ...issue, code: 'CORE_SELECTION_REQUIRED' }, '/projects/p/design-systems/d/themes/t', ''),
    ).toContain('/design-systems/d/settings?');
});

it('links a variation problem to the variation in Structure of its configuration', () => {
    const href = issueEditorHref(variationIssue, '/themes/t', '?versionId=v&section=problems&configuration=other');
    const query = new URLSearchParams(href.split('?')[1]);
    expect(href).toContain('/themes/t/components/compose-Chip?');
    expect(query.get('section')).toBe('tree');
    expect(query.get('configuration')).toBe('config');
    expect(query.get('variation')).toBe('v-size');
    expect(query.get('issueId')).toBe(variationIssue.issueId);
    expect(query.get('versionId')).toBe('v');
});
it('keeps the open configuration for a variation outside configurations', () => {
    const outside = {
        ...variationIssue,
        issueId: 'variation:v-size:CORE_VARIATION_PROP_CONFLICT',
        location: { ...variationIssue.location, appearanceId: null, appearanceName: null },
    };
    const query = new URLSearchParams(issueEditorHref(outside, '/themes/t', '?configuration=other').split('?')[1]);
    expect(query.get('configuration')).toBe('other');
    expect(query.get('section')).toBe('tree');
    expect(query.get('variation')).toBe('v-size');
});
it('drops the variation of a previous link when opening a property problem', () => {
    const query = new URLSearchParams(
        issueEditorHref(issue, '/themes/t', '?variation=v-size&section=tree').split('?')[1],
    );
    expect(query.get('variation')).toBeNull();
    expect(query.get('section')).toBe('style');
});
it('never matches a variation problem with a value source', () => {
    expect(issueMatchesSource(variationIssue, { kind: 'invariant' })).toBe(false);
    expect(
        issueMatchesSource(variationIssue, {
            kind: 'style',
            variationID: 'v-size',
            variationName: 'size',
            styleID: 's-xs',
            styleName: 'xs',
        }),
    ).toBe(false);
});
it('labels the jump to a variation problem', () => {
    render(
        <MemoryRouter initialEntries={['/themes/t/components/compose-Chip?section=problems']}>
            <ComponentProblems issues={[variationIssue]} retry={vi.fn()} />
            <Location />
        </MemoryRouter>,
    );
    fireEvent.click(screen.getByRole('button', { name: /Перейти к вариации/ }));
    expect(screen.getByTestId('location').textContent).toContain('variation=v-size');
});

it.each([
    [0, '0 проблем'],
    [1, '1 проблема'],
    [2, '2 проблемы'],
    [4, '4 проблемы'],
    [5, '5 проблем'],
    [11, '11 проблем'],
    [21, '21 проблема'],
    [22, '22 проблемы'],
    [111, '111 проблем'],
])('declines the problem count %i', async (count, expected) => {
    const { validationLabel } = await import('./model');
    expect(validationLabel(Number(count))).toBe(`Валидация (${expected})`);
});
