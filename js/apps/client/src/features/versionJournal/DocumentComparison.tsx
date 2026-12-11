import { useMemo } from 'react';
import { diffComm } from 'node-diff3';
import './documentComparison.css';

type SourceLine = { kind: 'context' | 'removed' | 'added'; content: string };
const labels = { context: 'Без изменений', removed: 'Удалено', added: 'Добавлено' };
const signs = { context: ' ', removed: '−', added: '+' };
const lines = (content: string) => content.replace(/\r\n?/g, '\n').split('\n');

/** Исходный Markdown показывается целиком: пробелы, пустые строки и таблицы не интерпретируются как разметка. */
export const DocumentComparison = ({ before, after }: { before: string; after: string }) => {
    const difference = useMemo(
        () =>
            diffComm(lines(before), lines(after)).flatMap<SourceLine>((region) => {
                if (region.common !== undefined) return region.common.map((content) => ({ kind: 'context', content }));
                return [
                    ...region.buffer1.map((content): SourceLine => ({ kind: 'removed', content })),
                    ...region.buffer2.map((content): SourceLine => ({ kind: 'added', content })),
                ];
            }),
        [before, after],
    );
    return (
        <section className="document-comparison" aria-label="Сравнение исходного Markdown">
            <div className="document-line-diff" tabIndex={0} role="region" aria-label="Построчное сравнение">
                {difference.map((line, index) => (
                    <div key={index} className={`document-diff-${line.kind}`}>
                        <span className="document-diff-sign" aria-label={labels[line.kind]}>
                            {signs[line.kind]}
                        </span>
                        <code>{line.content || '\u00a0'}</code>
                    </div>
                ))}
            </div>
        </section>
    );
};
