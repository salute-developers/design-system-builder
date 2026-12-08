import { diff3Merge } from 'node-diff3';

export type MergeFragment =
    | { kind: 'text'; lines: string[] }
    | { kind: 'conflict'; base: string[]; mine: string[]; remote: string[] };
export const normalizeMarkdown = (text: string) => text.replace(/\r\n?/g, '\n');
export const mergeDocument = (base: string, mine: string, remote: string): MergeFragment[] =>
    diff3Merge(
        normalizeMarkdown(mine).split('\n'),
        normalizeMarkdown(base).split('\n'),
        normalizeMarkdown(remote).split('\n'),
    ).map(
        (region): MergeFragment =>
            region.ok !== undefined
                ? { kind: 'text', lines: region.ok }
                : { kind: 'conflict', base: region.conflict.o, mine: region.conflict.a, remote: region.conflict.b },
    );
export const mergedText = (fragments: MergeFragment[]): string | null =>
    fragments.some((fragment) => fragment.kind === 'conflict')
        ? null
        : fragments.flatMap((fragment) => (fragment.kind === 'text' ? fragment.lines : [])).join('\n');
