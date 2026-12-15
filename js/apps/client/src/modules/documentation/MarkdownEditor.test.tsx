import { useState } from 'react';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, expect, it, vi } from 'vitest';
import { MarkdownEditor } from './MarkdownEditor';

beforeAll(() => {
    Range.prototype.getClientRects = () => [] as unknown as DOMRectList;
    Range.prototype.getBoundingClientRect = () => new DOMRect();
});
afterEach(cleanup);
it('панель, клавиатура и блокировка диалогом сохраняют историю ввода', () => {
    const save = vi.fn();
    const Host = ({ disabled = false }: { disabled?: boolean }) => {
        const [text, setText] = useState('Original');
        return <MarkdownEditor value={text} onChange={setText} onSave={save} disabled={disabled} />;
    };
    const view = render(<Host />);
    fireEvent.click(screen.getByTitle('Полужирный'));
    expect(screen.getByRole('textbox').textContent).toBe('****Original');
    view.rerender(<Host disabled />);
    expect(screen.getByTitle('Полужирный')).toBeDisabled();
    view.rerender(<Host />);
    fireEvent.click(screen.getByRole('button', { name: 'Отменить ввод' }));
    expect(screen.getByRole('textbox').textContent).toBe('Original');
    fireEvent.click(screen.getByRole('button', { name: 'Повторить ввод' }));
    expect(screen.getByRole('textbox').textContent).toBe('****Original');
    fireEvent.keyDown(screen.getByRole('textbox'), { key: 's', code: 'KeyS', ctrlKey: true });
    expect(save).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole('button', { name: 'Поиск' }));
    expect(screen.getByPlaceholderText('Найти')).toBeVisible();
});

it('Tab и Shift+Tab добавляют и удаляют отступ Markdown', () => {
    const Host = () => {
        const [text, setText] = useState('Original');
        return <MarkdownEditor value={text} onChange={setText} onSave={() => {}} />;
    };
    render(<Host />);
    const input = screen.getByRole('textbox');
    fireEvent.keyDown(input, { key: 'Tab', code: 'Tab' });
    expect(input.textContent).toBe('\tOriginal');
    fireEvent.keyDown(input, { key: 'Tab', code: 'Tab', shiftKey: true });
    expect(input.textContent).toBe('Original');
});
