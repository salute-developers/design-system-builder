import Markdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
export const MarkdownPreview = ({ content }: { content: string }) => (
    <article className="document-preview" aria-label="Предпросмотр Markdown">
        <Markdown
            remarkPlugins={[remarkGfm]}
            skipHtml
            disallowedElements={['img']}
            components={{
                a: ({ children, href }) => (
                    <a href={href} target="_blank" rel="noopener noreferrer">
                        {children}
                    </a>
                ),
            }}
        >
            {content}
        </Markdown>
    </article>
);
