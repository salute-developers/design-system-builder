import { describe, expect, it } from 'vitest';

import { isAiChatDraftView } from './aiChatAvailability';

describe('ai chat availability', () => {
    it('is available only in an editable draft', () => {
        expect(isAiChatDraftView({ readOnly: false })).toBe(true);
    });

    it('is hidden in a published version opened by versionId, semver or read boundary', () => {
        expect(isAiChatDraftView({ versionId: 'v1', readOnly: true })).toBe(false);
        expect(isAiChatDraftView({ version: '1.0.0', readOnly: true })).toBe(false);
        expect(isAiChatDraftView({ boundaryVersionId: 'v1', readOnly: true })).toBe(false);
        // Граница ещё грузится, а тема почему-то уже доступна на запись: semver в адресе всё равно скрывает чат.
        expect(isAiChatDraftView({ version: '1.0.0', readOnly: false })).toBe(false);
    });

    it('is hidden in a read-only draft but stays while the draft theme reloads', () => {
        expect(isAiChatDraftView({ readOnly: true })).toBe(false);
        expect(isAiChatDraftView({})).toBe(true);
    });
});
