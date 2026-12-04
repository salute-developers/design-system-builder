import { expect, test } from '../fixtures/versions.ts';

test.use({ viewport: { width: 800, height: 600 } });

test('Колесо мыши прокручивает предпросмотр типографики в узком окне', async ({ page, editorURL, pageReadiness }) => {
    test.setTimeout(120_000);
    const editor = page.getByTestId('typography-screen');
    const canvas = editor.getByRole('main');
    const last = canvas.getByRole('button').last();
    await pageReadiness.load(
        'Открытие типографики для проверки скролла',
        async () => {
            await page.goto(editorURL.replace(/\/colors$/u, '/typography'), { waitUntil: 'commit' });
        },
        async () => {
            await expect(last).toBeVisible({ timeout: 30_000 });
        },
    );
    await expect(last).not.toBeInViewport();

    // В узкой раскладке дерево, инспектор и борд находятся в общем scroll-контейнере.
    await editor.getByText('Предпросмотр', { exact: true }).hover();
    const before = await editor.evaluate((element) => element.scrollTop);
    await page.mouse.wheel(0, await editor.evaluate((element) => element.scrollHeight));
    await expect.poll(() => editor.evaluate((element) => element.scrollTop)).toBeGreaterThan(before);
    await expect(last).toBeInViewport();
    await last.click();
    await expect(last).toHaveAttribute('aria-pressed', 'true');
});
