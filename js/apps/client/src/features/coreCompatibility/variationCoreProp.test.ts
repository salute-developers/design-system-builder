import { describe, expect, it } from 'vitest';

import type { CoreIssue } from '../../api/coreCompatibilityRepository';
import { coreIssueText, issueScope } from './model';

const issue = (overrides: Partial<CoreIssue> = {}): CoreIssue => ({
    issueId: 'variation:v1:CORE_VARIATION_PROP_CONFLICT',
    code: 'CORE_VARIATION_PROP_CONFLICT',
    severity: 'blocking',
    location: {
        componentId: 'c1',
        componentName: 'Progress',
        platform: 'web',
        appearanceId: null,
        appearanceName: null,
        propertyId: null,
        propertyName: null,
        valueKind: null,
        valueId: null,
        styleIds: [],
        styleLabels: [],
        states: [],
        revision: null,
        variationId: 'v1',
        variationName: 'title',
    },
    storedValue: null,
    allowedActions: [],
    details: { coreProp: 'title', kind: 'reserved' },
    ...overrides,
});

describe('проблема уровня вариации', () => {
    it('называет вариацию и причину', () => {
        expect(issueScope(issue())).toBe('Вариация title');
        expect(coreIssueText(issue())).toBe(
            'Имя занято свойством «title» компонента в библиотеке: переименуйте вариацию',
        );
    });

    it('прочие проблемы показываются по коду', () => {
        expect(coreIssueText(issue({ code: 'CORE_TOKEN_UNAVAILABLE', details: null }))).toBe(
            'Токен отсутствует или отключён',
        );
    });
});
