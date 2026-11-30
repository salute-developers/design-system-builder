/**
 * Turndown has already escaped prose for Markdown. Preserve each literal backslash
 * before a pipe without leaving a backslash that could escape the column separator.
 */
export function escapeTablePipes(markdown: string): string {
    return markdown.replace(/\\+\|?|\|/g, (token) => {
        if (token === '|') {
            return '\\|';
        }
        if (token.endsWith('|')) {
            return '&#92;'.repeat(Math.ceil((token.length - 1) / 2)) + '&#124;';
        }
        return token;
    });
}

/** Code spans do not decode entities. Use literal inline HTML for the ambiguous backslash-pipe sequence. */
export function literalTableCode(value: string): string {
    const literal = value.replace(/[^\p{L}\p{N} ]/gu, (char) => `&#${char.codePointAt(0)};`);
    return `<code>${literal}</code>`;
}
