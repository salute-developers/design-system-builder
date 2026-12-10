import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { DocumentComparison } from './DocumentComparison';

afterEach(cleanup);
it('показывает только построчное сравнение без исполнения разметки', () => {
    const before = '| A |\n\n<script>old</script>\n';
    const after = '| B |\n\n<script>new</script>\n';
    const { container } = render(<DocumentComparison before={before} after={after} />);
    expect(screen.getAllByLabelText('Удалено')).toHaveLength(2);
    expect(screen.getAllByLabelText('Добавлено')).toHaveLength(2);
    expect(container.querySelector('script')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Исходные тексты' })).toBeNull();
    expect(screen.getByRole('region', { name: 'Построчное сравнение' })).toHaveAttribute('tabindex', '0');
});
