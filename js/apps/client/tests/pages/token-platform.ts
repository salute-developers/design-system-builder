import type { Page } from '@playwright/test';

export type PreviewPlatform = 'Web' | 'iOS' | 'Android';

/** Общий переключатель платформы предпросмотра трёх редакторов токенов. */
export async function selectPreviewPlatform(page: Page, platform: PreviewPlatform): Promise<void> {
    await page.getByRole('button', { name: /^Платформа: /u }).click();
    await page.getByRole('menuitemradio', { name: platform, exact: true }).click();
    await page.getByRole('button', { name: `Платформа: ${platform}`, exact: true }).waitFor();
}
