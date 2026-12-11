import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';

import { ReadAnswer } from './ReadAnswer';

afterEach(cleanup);

it('renders code verbatim and shows a swatch only for colours in prose', () => {
    const { container } = render(<ReadAnswer text={'PR #123, #abc, #1234. Фон #ffffff, текст #001122ff\n```json\n{"color":"#000000"}\n```'} />);
    expect(screen.getByLabelText('json').textContent).toBe('{"color":"#000000"}\n');
    expect(container.querySelectorAll('span[style*="background-color"]')).toHaveLength(2);
});

it('treats markup in an answer as text', () => {
    const { container } = render(<ReadAnswer text={'<button>пример</button>'} />);
    expect(container.querySelector('button')).toBeNull();
    expect(container.textContent).toBe('<button>пример</button>');
});

it('links an HTTPS citation next to a copyable snippet and preserves the code literally', () => {
    const source = 'https://docs.example.org/api/Button(v2)#usage';
    const citation = `[Документация Button](${source})`;
    render(<ReadAnswer text={`${citation}\n\`\`\`tsx\n// ${citation}\n\`\`\``} />);
    const link = screen.getByRole('link', { name: 'Документация Button' });
    expect(link.getAttribute('href')).toBe(source);
    expect(link.getAttribute('rel')).toContain('noopener');
    expect(screen.getAllByRole('link')).toHaveLength(1);
    expect(screen.getByLabelText('tsx').textContent).toBe(`// ${citation}\n`);
    expect(screen.getByRole('button', { name: 'Скопировать код' })).toBeTruthy();
});

it('leaves HTML, inline code, image syntax and unsupported link targets as literal text', () => {
    const text = [
        '<a href="https://docs.example.org">HTML</a>',
        '<img alt="[Ссылка](https://docs.example.org)">',
        '`[Код](https://docs.example.org)`',
        '![Картинка](https://docs.example.org/img.png)',
        '[Локально](/docs) [HTTP](http://docs.example.org) [Данные](data:text/html,test)',
        '[Скрипт](javascript:alert(1)) [Ошибка](https://%)',
    ].join('\n');
    const { container } = render(<ReadAnswer text={text} />);
    expect(screen.queryByRole('link')).toBeNull();
    expect(container.querySelector('img')).toBeNull();
    expect(container.textContent).toBe(text);
});

it('copies the model’s code verbatim', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
    render(<ReadAnswer text={'Пример\n```swift\nlet gap = 6\n```'} />);
    fireEvent.click(screen.getByRole('button', { name: 'Скопировать код' }));
    expect(await screen.findByText('Скопировано')).toBeTruthy();
    expect(writeText).toHaveBeenCalledWith('let gap = 6\n');
});
