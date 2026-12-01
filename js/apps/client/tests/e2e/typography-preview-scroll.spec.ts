import { expect, test } from '../fixtures/versions.ts';

test.use({ viewport: { width: 800, height: 600 } });

test('Колесо мыши прокручивает предпросмотр типографики в узком окне', async ({ page, editorURL }) => {
    await page.goto(editorURL.replace(/\/colors$/u, '/typography'));
    const editor = page.getByTestId('typography-screen');
    const last = editor.getByRole('main').getByRole('button').last();
    await expect(last).toBeVisible();
    await expect(last).not.toBeInViewport();

    await editor.getByText('Предпросмотр', { exact: true }).hover();
    await page.mouse.wheel(0, await editor.evaluate((element) => element.scrollHeight));
    await expect(last).toBeInViewport();
    await last.click();
    await expect(last).toHaveAttribute('aria-pressed', 'true');
});
