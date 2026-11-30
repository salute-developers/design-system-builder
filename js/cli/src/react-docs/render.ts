import { parseHTML } from 'linkedom';
import LZString from 'lz-string';
import TurndownService from 'turndown';
import { sandbox } from './schema.ts';
import { escapeTablePipes, literalTableCode } from './table.ts';

type Resolve = (destination: string, kind: 'link' | 'image') => string;

const alertTypes: Record<string, string> = {
    info: 'NOTE',
    secondary: 'NOTE',
    success: 'TIP',
    tip: 'TIP',
    caution: 'WARNING',
    warning: 'WARNING',
    danger: 'CAUTION',
    important: 'IMPORTANT',
};

function sandboxSource(href: string): string | undefined {
    try {
        const url = new URL(href);
        if (url.origin + url.pathname !== 'https://codesandbox.io/api/v1/sandboxes/define') {
            return;
        }
        const encoded = url.searchParams.get('parameters') ?? '';
        // The Plasma SSR embeds a URL-safe LZ-string containing a whole sandbox.
        // Only unpack small inline examples and only read the authored App module.
        if (!/^[\w-]{1,8192}$/.test(encoded)) {
            return;
        }
        const json = LZString.decompressFromBase64(encoded.replace(/-/g, '+').replace(/_/g, '/'));
        if (!json || json.length > 256 * 1024) {
            return;
        }
        return sandbox.parse(JSON.parse(json)).files['src/App.js'].content;
    } catch {
        // A new or invalid sandbox format still leaves the original runnable link.
    }
}

function prepareCode(body: Element) {
    for (const pre of body.querySelectorAll('pre')) {
        const code = pre.querySelector('code') ?? pre;
        const language = (code.closest('[class*="language-"]')?.className ?? '').match(/\blanguage-([\w.+#-]+)/)?.[1];
        for (const br of code.querySelectorAll('br')) {
            br.replaceWith('\n');
        }

        const lines = Array.from(code.querySelectorAll('.token-line'));
        let source = lines.length
            ? lines.map((line) => line.textContent.replace(/\n$/, '')).join('\n')
            : code.textContent;
        if (!source.trim()) {
            const sandbox = pre.closest('[class*="playgroundContainer"]')?.querySelector('a[href*="codesandbox.io/"]');
            source = sandboxSource(sandbox?.getAttribute('href') ?? '') ?? '';
        }
        if (source.trim()) {
            pre.textContent = source;
            pre.setAttribute('data-language', language ?? '');
        } else {
            pre.remove();
        }
    }
}

function labelTabs(body: Element) {
    for (const list of body.querySelectorAll('[role="tablist"]')) {
        const container = list.closest('.tabs-container');
        const group = container ?? list.parentElement;
        const panels = Array.from(group?.querySelectorAll('[role="tabpanel"]') ?? []).filter(
            (panel) => panel.closest('.tabs-container') === container,
        );
        const tabs = Array.from(list.querySelectorAll('[role="tab"]'));
        const selected = tabs.find((tab) => tab.getAttribute('aria-selected') === 'true');
        panels.forEach((panel, index) => {
            const linked = tabs.find(
                (tab) =>
                    panel.getAttribute('aria-labelledby') === tab.id || tab.getAttribute('aria-controls') === panel.id,
            );
            const tab = linked ?? (panels.length === 1 ? selected : undefined) ?? tabs[index];
            if (!tab) {
                return;
            }
            const label = body.ownerDocument.createElement('strong');
            label.textContent = tab.textContent;
            const paragraph = body.ownerDocument.createElement('p');
            paragraph.append(label);
            panel.prepend(paragraph);
        });
        list.remove();
    }
}

function markdownRenderer() {
    const renderer = new TurndownService({ headingStyle: 'atx', bulletListMarker: '-', codeBlockStyle: 'fenced' });
    // Rendered prose can contain literal HTML/JSX examples and MDX expressions.
    const escape = renderer.escape.bind(renderer);
    renderer.escape = (text) => escape(text).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/{/g, '&#123;');

    renderer.addRule('codeBlock', {
        filter: 'pre',
        replacement: (_content, pre) => {
            const source = pre.textContent.replace(/\n$/, '');
            const longest = (source.match(/`+/g) ?? []).reduce((max, run) => Math.max(max, run.length), 2);
            const fence = '`'.repeat(longest + 1);
            return `\n\n${fence}${pre.getAttribute('data-language') ?? ''}\n${source}\n${fence}\n\n`;
        },
    });
    renderer.addRule('admonitionHeading', {
        filter: (node) => node.className.includes('admonitionHeading'),
        replacement: (content) => `\n\n**${content.trim()}**\n\n`,
    });
    renderer.addRule('admonition', {
        filter: (node) => node.classList.contains('theme-admonition') || node.classList.contains('alert'),
        replacement: (content, node) => {
            const type = node.className.match(/(?:theme-admonition-|alert--)([\w-]+)/)?.[1] ?? '';
            return `\n\n> [!${alertTypes[type] ?? 'NOTE'}]\n${content.trim().replace(/^/gm, '> ')}\n\n`;
        },
    });
    renderer.addRule('literalTableCode', {
        filter: (node) =>
            node.nodeName === 'CODE' && node.closest('th, td') !== null && node.textContent.includes('\\|'),
        replacement: (_content, node) => literalTableCode(node.textContent),
    });
    renderer.addRule('table', {
        filter: 'table',
        replacement: (_content, table) => {
            const rows = Array.from(table.querySelectorAll('tr')).filter((row) => row.closest('table') === table);
            if (!rows.length) {
                return '';
            }
            const cells = rows.map((row) =>
                Array.from(row.children, (cell) =>
                    escapeTablePipes(renderer.turndown(cell as HTMLElement)).replace(/ *\n+ */g, '<br />'),
                ),
            );
            const width = Math.max(...cells.map((row) => row.length));
            if (!rows[0].querySelector('th')) {
                cells.unshift([]);
            }
            cells.splice(1, 0, Array<string>(width).fill('---'));
            const lines = cells.map((row) => {
                while (row.length < width) {
                    row.push('');
                }
                return `| ${row.join(' | ')} |`;
            });
            return `\n\n${lines.join('\n')}\n\n`;
        },
    });
    return renderer;
}

export function readReactDoc(
    html: string,
): { title: string; canonical?: string; markdown(resolve: Resolve): string } | null {
    const { document } = parseHTML(html);
    if (document.querySelector('html.plugin-blog, html.blog-wrapper')) {
        return null;
    }
    const body = document.querySelector<HTMLElement>('.theme-doc-markdown, article .markdown, article.markdown');
    if (!body) {
        return null;
    }
    const canonical = document.querySelector('link[rel~="canonical"]')?.getAttribute('href') ?? undefined;
    const controls = [
        'nav',
        '.table-of-contents',
        '.theme-doc-toc-mobile',
        '.theme-doc-toc-desktop',
        '.theme-doc-footer',
        '.pagination-nav',
        '.hash-link',
        'script',
        'style',
        'noscript',
        'svg',
        'button:not([role="tab"])',
        '[class*="playgroundHeader"]',
        '[class*="codeLineNumber"]',
    ];
    for (const node of body.querySelectorAll(controls.join(','))) {
        node.remove();
    }
    const heading = body.querySelector('h1');
    const title = (heading?.textContent || document.querySelector('title')?.textContent.split(' | ')[0] || '').trim();
    if (!heading && title) {
        const h1 = document.createElement('h1');
        h1.textContent = title;
        body.prepend(h1);
    }

    return {
        title,
        canonical,
        markdown(resolve) {
            const copy = body.cloneNode(true) as HTMLElement;
            labelTabs(copy);
            prepareCode(copy);
            for (const element of copy.querySelectorAll('a[href], img[src]')) {
                const image = element.tagName === 'IMG';
                const attr = image ? 'src' : 'href';
                element.setAttribute(attr, resolve(element.getAttribute(attr)!, image ? 'image' : 'link'));
            }
            return markdownRenderer().turndown(copy) + '\n';
        },
    };
}
