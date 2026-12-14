import { Fragment, type ReactNode } from 'react';
import { CodeSnippet } from './CopyableRead';

// Inline code, HTML tags and image syntax stay literal. Recognize links and hex colours only in prose.
const inlineTokens = /`[^`\n]*`|<[^<>\n]*>|!?\[(?<label>[^\[\]\n]+)\]\((?<href>https:\/\/(?:[^\s<>()\\]|\([^\s<>()\\]*\))+)\)|(?<color>#[\da-f]{6}(?:[\da-f]{2})?\b)/gi;

function renderProse(text: string): ReactNode[] {
    const nodes: ReactNode[] = [];
    let offset = 0;
    for (const match of text.matchAll(inlineTokens)) {
        const start = match.index;
        nodes.push(text.slice(offset, start));
        const { label, href, color } = match.groups!;
        let node: ReactNode = match[0];
        if (href && !match[0].startsWith('!')) {
            try {
                const url = new URL(href);
                if (url.protocol === 'https:') {
                    node = (
                        <a
                            key={start}
                            href={url.href}
                            target="_blank"
                            rel="noopener noreferrer"
                            style={{ color: 'inherit', textDecoration: 'underline' }}
                        >
                            {label}
                        </a>
                    );
                }
            } catch {
                // A malformed destination stays visible as written.
            }
        } else if (color) {
            node = (
                <span key={start}>
                    <span
                        aria-hidden="true"
                        style={{
                            display: 'inline-block',
                            width: '0.85em',
                            height: '0.85em',
                            border: '1px solid currentColor',
                            marginRight: '0.3em',
                            backgroundColor: color,
                        }}
                    />
                    {color}
                </span>
            );
        }
        nodes.push(node);
        offset = start + match[0].length;
    }
    nodes.push(text.slice(offset));
    return nodes;
}

/** Отображает текст, HTTPS-ссылки, блоки кода и образцы HEX. HTML из ответа модели остаётся текстом. */
export function ReadAnswer({ text }: { text: string }) {
    return text.split(/(```[^\n]*\n[\s\S]*?```)/g).map((part, index) => {
        if (part.startsWith('```') && part.endsWith('```')) {
            const line = part.indexOf('\n');
            const language = part.slice(3, line).trim();
            return <CodeSnippet key={index} language={language} code={part.slice(line + 1, -3)} />;
        }
        return <Fragment key={index}>{renderProse(part)}</Fragment>;
    });
}
