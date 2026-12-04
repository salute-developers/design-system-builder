import type { Locator, Page } from '@playwright/test';
import type { PageReadiness } from '../helpers/page-readiness.ts';
import { selectPreviewPlatform } from './token-platform.ts';
import type { PreviewPlatform } from './token-platform.ts';

const sectionLabels = { radius: 'Радиусы', spacing: 'Отступы', shadow: 'Тени' } as const;
type SizeSection = keyof typeof sectionLabels;

export class SizesPage {
    readonly navigationButton: Locator;
    readonly screen: Locator;
    readonly value: Locator;
    readonly saveStatus: Locator;
    readonly viewer: Locator;
    private readonly url: string;
    private readonly page: Page;
    private readonly readiness: PageReadiness;

    constructor(page: Page, url: string, readiness: PageReadiness) {
        this.page = page;
        this.url = url;
        this.readiness = readiness;
        this.navigationButton = page.getByRole('button', { name: 'Отступы, радиусы и тени', exact: true });
        this.screen = page.getByTestId('size-tokens-screen');
        this.value = this.screen.getByRole('textbox', { name: 'Значение, px', exact: true });
        this.saveStatus = this.screen.getByTestId('size-tokens-save-status');
        this.viewer = page.getByRole('status').filter({ hasText: /^Только просмотр$/u });
    }

    row(tokenId: string): Locator {
        return this.screen.locator(`button[data-token-id="${tokenId}"]`);
    }

    tile(name: string): Locator {
        return this.screen.getByRole('button', { name, exact: true });
    }

    layerField(field: 'X' | 'Y' | 'Blur' | 'Spread' | 'HEX', layer = 1, scope = 'Веб'): Locator {
        return this.screen.getByRole('textbox', { name: `${scope}, слой ${layer}, ${field}`, exact: true });
    }

    platformValue(platform: 'iOS' | 'Android'): Locator {
        return this.screen.getByRole('textbox', { name: `Значение ${platform}, px`, exact: true });
    }

    async selectPlatform(platform: PreviewPlatform): Promise<void> {
        await selectPreviewPlatform(this.page, platform);
    }

    layerSection(platform: 'web' | 'ios' = 'web'): Locator {
        return platform === 'web'
            ? this.screen.getByTestId('layers-0').locator('..')
            : this.screen.getByTestId('override-layers-ios');
    }

    shadowPreview(name: string): Locator {
        return this.screen
            .getByTestId('shadow-grid')
            .getByRole('button', { name, exact: true })
            .locator('.st-shadow-preview b');
    }

    async select(section: SizeSection, tokenId: string): Promise<void> {
        const toggle = this.screen
            .getByTestId('size-section-' + section)
            .getByRole('button', { name: sectionLabels[section], exact: true });
        if ((await toggle.getAttribute('aria-expanded')) === 'false') await toggle.click();
        await this.row(tokenId).click();
    }

    async waitForReady(): Promise<void> {
        await this.readiness.section('Редактор размеров: готовность данных', this.screen, {
            requiredReads: ['project', 'tokens', 'token-values', 'token-groups', 'tenants'],
        });
    }

    async open(): Promise<void> {
        await this.readiness.run('Открытие редактора размеров', async () => {
            await this.page.goto(this.url, { waitUntil: 'commit' });
            await this.waitForReady();
        });
    }

    async reload(): Promise<void> {
        await this.readiness.run('Повторная загрузка редактора размеров', async () => {
            await this.page.reload({ waitUntil: 'commit' });
            await this.waitForReady();
        });
    }
}
