import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
afterEach(cleanup);
import { MarkdownPreview } from './MarkdownPreview';
import { DocumentConflictDialog } from './DocumentConflictDialog';

describe('Markdown в DS Builder', () => {
    it('показывает таблицы и ссылки без картинок, HTML и небезопасных URL', () => {
        const { container } = render(
            <MarkdownPreview
                content={
                    '# Документ\n\n| A | B |\n| --- | --- |\n| x | y |\n\n![image](https://example.test/image.png)\n\n<script>alert(1)</script>\n\n[bad](javascript:alert(1))\n\n[good](https://example.test)'
                }
            />,
        );
        expect(screen.getByRole('heading', { name: 'Документ' })).toBeVisible();
        expect(screen.getByRole('table')).toHaveTextContent('xy');
        expect(container.querySelector('img')).toBeNull();
        expect(container.querySelector('script')).toBeNull();
        expect(screen.getByRole('link', { name: 'good' })).toHaveAttribute('rel', 'noopener noreferrer');
        expect(screen.queryByText('bad')?.getAttribute('href')).not.toContain('javascript:');
    });
    it('показывает имя из шаблона буквально, включая URL, email, кавычки и HTML-сущность', () => {
        const name = 'https://example.test/`` www.example.test test@example.test R&amp;D';
        render(<MarkdownPreview content={'# ``` ' + name + ' ```'} />);
        expect(screen.getByRole('heading', { name })).toBeVisible();
        expect(screen.queryByRole('link')).toBeNull();
    });
    it('требует явного решения каждого фрагмента и сохраняет непересекающуюся часть', () => {
        const resolve = vi.fn();
        render(
            <DocumentConflictDialog
                dialog={{
                    purpose: 'save',
                    root: 'mine',
                    remote: {} as never,
                    fragments: [
                        { kind: 'text', lines: ['unchanged'] },
                        { kind: 'conflict', base: ['base'], mine: ['mine'], remote: ['remote'] },
                    ],
                }}
                saving={false}
                onCancel={vi.fn()}
                onResolve={resolve}
            />,
        );
        expect(screen.getByRole('button', { name: 'Сохранить результат' })).toBeDisabled();
        fireEvent.click(screen.getByRole('button', { name: 'Оставить мой' }));
        expect(screen.getByRole('button', { name: 'Сохранить результат' })).toBeEnabled();
        fireEvent.change(screen.getByRole('textbox', { name: 'Итоговый документ' }), {
            target: { value: 'unchanged\nmanual' },
        });
        fireEvent.click(screen.getByRole('button', { name: 'Сохранить результат' }));
        expect(resolve).toHaveBeenCalledWith('unchanged\nmanual');
    });
    it('локальное разрешение не предлагает серверную запись', () => {
        render(
            <DocumentConflictDialog
                dialog={{
                    purpose: 'local',
                    root: 'mine',
                    remote: {} as never,
                    fragments: [{ kind: 'text', lines: ['late'] }],
                }}
                saving={false}
                onCancel={vi.fn()}
                onResolve={vi.fn()}
            />,
        );
        expect(screen.getByRole('button', { name: 'Применить в редактор' })).toBeEnabled();
        expect(screen.queryByRole('button', { name: 'Сохранить результат' })).toBeNull();
    });
});
