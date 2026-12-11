import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { readReactDoc } from './render.ts';

const render = (html: string) =>
    readReactDoc(`<article><div class="markdown">${html}</div></article>`)!.markdown((url) => url);

describe('Docusaurus React documentation', () => {
    it('identifies doc pages and retains their canonical URL and article heading', () => {
        assert.equal(readReactDoc('<main><h1>Not found</h1></main>'), null);
        assert.equal(
            readReactDoc(
                '<html class="plugin-blog blog-wrapper"><article><div class="markdown">Blog post</div></article></html>',
            ),
            null,
        );
        const page = readReactDoc(`
            <link rel="canonical" href="https://example.test/components/button/">
            <nav>All pages</nav><article><nav>Breadcrumbs</nav>
            <div class="theme-doc-markdown"><header><h1>Button <code>API</code></h1></header>
            <p>Before <strong>bold</strong> and <em>italic</em>.</p>
            <h2 id="sizes">Sizes<a class="hash-link" href="#sizes">#</a></h2>
            <nav class="table-of-contents">On this page</nav><script>bad()</script><button>Copy</button>
            </div><footer>Edit this page</footer></article>`);
        assert.equal(page?.title, 'Button API');
        assert.equal(page?.canonical, 'https://example.test/components/button/');
        assert.equal(
            page?.markdown((url) => url),
            '# Button `API`\n\nBefore **bold** and _italic_.\n\n## Sizes\n',
        );
    });

    it('passes page and image URLs through the resolver on each independent render', () => {
        const page = readReactDoc(`<article><div class="markdown"><h1>Links</h1>
            <a href="../one?a=2&amp;b=3">Next</a> <img src="../Some%20Image.svg" alt="Diagram"></div></article>`)!;
        const first = page.markdown((url, kind) => `mapped/${kind}/${url}`);
        assert.match(first, /\[Next\]\(mapped\/link\/\.\.\/one\?a=2&b=3\)/);
        assert.match(first, /!\[Diagram\]\(mapped\/image\/\.\.\/Some%20Image\.svg\)/);
        assert.match(
            page.markdown((url) => url),
            /\[Next\]\(\.\.\/one/,
        );
    });

    it('preserves Prism code, line breaks, indentation and literal backticks inside the fence', () => {
        const md = render(
            '<div class="language-tsx"><pre><code><span class="token-line"><span class="token">const</span> a = "&#96;&#96;&#96;";<br></span><span class="token-line">    &lt;Button/&gt;<br></span></code></pre><button>Copy</button></div>',
        );
        assert.equal(md, '````tsx\nconst a = "```";\n    <Button/>\n````\n');
    });

    it('retains formatted table cells and escapes their pipes', () => {
        const md = render(
            '<table><thead><tr><th>Prop</th><th>Description</th></tr></thead><tbody><tr><td><code>size</code></td><td><code>S | M</code><br>See <a href="./api">API</a></td></tr></tbody></table>',
        );
        assert.match(md, /\| Prop \| Description \|\n\| --- \| --- \|/);
        assert.match(md, /\| `size` \| `S \\\| M`<br\s*\/>See \[API\]\(\.\/api\) \|/);
    });

    it('keeps backslashes beside table pipes without changing other Markdown escapes', () => {
        const md = render(String.raw`<table><tr><th>Text</th><th>Code</th></tr>
            <tr><td>one\|two and <strong>bold</strong></td><td><code>one\|two</code></td></tr>
            <tr><td>one\\|two</td><td><code>C:\dir</code></td></tr></table>`);
        assert.ok(md.includes('| one&#92;&#124;two and **bold** | <code>one&#92;&#124;two</code> |'));
        assert.ok(md.includes(String.raw`| one&#92;&#92;&#124;two | ` + '`C:\\dir` |'));
    });

    it('retains admonition titles and all tabs including inactive content', () => {
        const md = render(`<div class="theme-admonition theme-admonition-caution alert alert--warning">
            <div class="admonitionHeading_ab">Custom warning</div><div><p>Keep <code>value</code>.</p></div></div>
            <div class="tabs-container"><ul role="tablist">
            <li role="tab" id="tab-a">npm</li><li role="tab" id="tab-b">yarn</li></ul><div>
            <div role="tabpanel" aria-labelledby="tab-a">npm install</div>
            <div role="tabpanel" aria-labelledby="tab-b" hidden>yarn add</div></div></div>`);
        assert.match(md, /> \[!WARNING\][\s\S]*> \*\*Custom warning\*\*[\s\S]*> Keep `value`\./);
        assert.match(md, /\*\*npm\*\*[\s\S]*npm install[\s\S]*\*\*yarn\*\*[\s\S]*yarn add/);
    });

    it('keeps labels paired with their own panels in nested and lazy tabsets', () => {
        const md = render(`<div class="tabs-container"><ul role="tablist">
            <li role="tab">Web</li><li role="tab">Mobile</li></ul>
            <div role="tabpanel"><div class="tabs-container"><ul role="tablist">
            <li role="tab" aria-selected="false">Vue</li><li role="tab" aria-selected="true">React</li></ul>
            <div role="tabpanel">React only</div></div></div>
            <div role="tabpanel" hidden>Mobile only</div></div>`);
        assert.match(md, /\*\*Web\*\*[\s\S]*\*\*React\*\*[\s\S]*React only[\s\S]*\*\*Mobile\*\*[\s\S]*Mobile only/);
        assert.doesNotMatch(md, /Vue/);
    });

    it('restores the original app source from a Plasma SSR playground and keeps the runnable link', () => {
        // CodeSandbox getParameters({files: {'src/App.js': {…}, 'src/index.js': {…}}}).
        const parameters =
            'N4IgZglgNgpgziAXKOAnAxgegIIAdcB0AVgsiBHAEIQB2AhqgJ5Jh1RwwA0I6A9jQBcYgpCBgAPXL1QCABHxpw5eXLIC8sgBQBKdQD5ZAHkoBXAQP6zMegNwgAvtzRZaAEwnFSoBUJGIQAEa8vAJKqHS4Og729kA';
        const playground = (value: string) =>
            `<div class="playgroundContainer_ab"><div class="playgroundHeader_x">Live Editor</div><pre class="language-tsx"><span class="token-line">\n</span></pre><div class="playgroundHeader_x">Result</div><a href="https://codesandbox.io/api/v1/sandboxes/define?parameters=${value}">Open in CodeSandbox</a></div>`;
        const md = render(playground(parameters));
        assert.match(md, /```tsx\nexport const App = \(\) => <Button \/>;\n```/);
        assert.match(md, /\[Open in CodeSandbox\]\(https:\/\/codesandbox\.io/);
        assert.doesNotMatch(md, /bootstrap|Live Editor|Result/);
        assert.doesNotMatch(render(playground('unreadable')), /```|Live Editor|Result/);
    });
});
