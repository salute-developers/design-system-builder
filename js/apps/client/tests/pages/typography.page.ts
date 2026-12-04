import type { PageReadiness } from '../helpers/page-readiness.ts';
import { colorEditorReadyTimeoutMs } from '../config/timeouts.ts';
import { expect, type Locator, type Page } from '@playwright/test';
import { selectPreviewPlatform } from './token-platform.ts';
import type { PreviewPlatform } from './token-platform.ts';

/** Экраны, Body M и числовые поля подтверждены исследованием Playwright. */
export class TypographyPage {
    readonly size: Locator;
    readonly lineHeight: Locator;
    readonly letterSpacing: Locator;
    readonly saved: Locator;
    private readonly page: Page;
    protected readonly readiness: PageReadiness;
    private variant: 'Regular' | 'Medium' | 'Bold' = 'Regular';

    get bodyM(): Locator {
        return this.page.getByRole('main').getByRole('button', { name: new RegExp(`^Body M ${this.variant}, `, 'u') });
    }

    get sample(): Locator {
        return this.bodyM.locator('[data-preview]');
    }

    constructor(page: Page, readiness: PageReadiness) {
        this.page = page;
        this.readiness = readiness;
        const inspector = page.locator('.typography-inspector');
        this.size = inspector.getByRole('textbox', { name: /^Size(?: iOS| Android)?$/u });
        this.lineHeight = inspector.getByRole('textbox', { name: /^Line Height(?: iOS| Android)?$/u });
        this.letterSpacing = inspector.getByRole('textbox', { name: /^Letter Spacing(?: iOS| Android)?$/u });
        this.saved = page.getByRole('status', { name: /^Последнее сохранение — /u });
    }

    async selectScreen(
        label: string,
        selection?: Readonly<{ tokenId: string; variant: 'Regular' | 'Medium' | 'Bold' }>,
    ): Promise<void> {
        const expected = selection ? new URL(this.page.url()) : undefined;
        if (selection && expected) {
            this.variant = selection.variant;
            expected.searchParams.set('tokenId', selection.tokenId);
        }
        const tab = this.page.getByRole('tab', { name: label, exact: true });
        const select = async () => {
            await tab.waitFor({ state: 'visible', timeout: colorEditorReadyTimeoutMs });
            await tab.click();
        };
        await this.readiness.load(
            'Типографика: готовность экрана ' + label,
            select,
            async () => {
                await this.bodyM.waitFor({ state: 'visible', timeout: colorEditorReadyTimeoutMs });
                if (expected) {
                    await expect(tab).toHaveAttribute('aria-selected', 'true');
                    await this.bodyM.click();
                    await expect(this.page).toHaveURL(expected.href, { timeout: colorEditorReadyTimeoutMs });
                    await expect(tab).toHaveAttribute('aria-selected', 'true');
                    await expect(this.bodyM).toHaveAttribute('aria-pressed', 'true');
                }
            },
            {
                requiredReads: ['project', 'typography-styles', 'tokens', 'token-values', 'tenants'],
                restore: select,
                expectedURL: expected?.href,
            },
        );
        if (!selection) await this.bodyM.click();
        await this.size.waitFor({ state: 'visible' });
    }

    async selectVariant(variant: 'Regular' | 'Medium' | 'Bold'): Promise<void> {
        this.variant = variant;
        await this.bodyM.click();
    }

    weight(variant: 'Regular' | 'Medium' | 'Bold', platform?: 'iOS' | 'Android'): Locator {
        return this.page.getByRole('button', {
            name: `Weight ${variant}${platform ? ' ' + platform : ''}`,
            exact: true,
        });
    }

    overrideRow(field: Locator): Locator {
        return field.locator(
            'xpath=ancestor::div[contains(concat(" ", normalize-space(@class), " "), " typography-overridable ")][1]',
        );
    }

    fieldMessage(field: Locator): Locator {
        // RowMessages выводится после общей пары полей, а не внутри одного overridable.
        return this.overrideRow(field).locator('..').locator('xpath=following-sibling::*[1]');
    }

    async selectPlatform(platform: PreviewPlatform): Promise<void> {
        await selectPreviewPlatform(this.page, platform);
    }

    async setWeight(
        variant: 'Regular' | 'Medium' | 'Bold',
        option: string,
        platform?: 'iOS' | 'Android',
    ): Promise<void> {
        await this.weight(variant, platform).click();
        await this.page.getByRole('option', { name: option, exact: true }).click();
    }
}
