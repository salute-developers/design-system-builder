import { describe, expect, it } from 'vitest';
import { mergeDocument, mergedText } from './mergeDocument';

describe('построчное слияние Markdown', () => {
    it.each([
        ['A\n\nB\n', 'a\n\nB\n', 'A\n\nb\n', 'a\n\nb\n'],
        ['A\n', 'X\nA\n', 'X\nA\n', 'X\nA\n'],
        ['A\n\nB\n', '\nB\n', 'A\n\nb\n', '\nb\n'],
        ['', '', '', ''],
        ['A\r\n', 'A\r\n', 'B\r\n', 'B\n'],
    ])('сохраняет строки и завершающий перевод', (base, mine, remote, result) => {
        expect(mergedText(mergeDocument(base, mine, remote))).toBe(result);
    });
    it('соседние изменения допустимо требуют явного разрешения', () => {
        const fragments = mergeDocument('A\nB', 'a\nB', 'A\nb');
        const result = mergedText(fragments);
        expect(result === 'a\nb' || fragments.some((item) => item.kind === 'conflict')).toBe(true);
    });
    it('правки одной строки таблицы не теряются', () => {
        expect(mergedText(mergeDocument('| A | B |', '| a | B |', '| A | b |'))).toBeNull();
    });
});
