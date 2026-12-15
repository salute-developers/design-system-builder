import type { Page, Locator } from '@playwright/test';
import { TypographyPage } from './typography.page.ts';
import type { PageReadiness } from '../helpers/page-readiness.ts';
import { sectionReadyTimeoutMs } from '../config/timeouts.ts';

export class ViewerTypographyPage extends TypographyPage {
    private readonly browserPage: Page;
    private readonly targetURL: string;
    readonly tree: Locator;
    readonly inspector: Locator;
    readonly readOnly: Locator;
    readonly iosSize: Locator;
    readonly bodyMRow: Locator;
    readonly mutationControls: Locator;

    constructor(browserPage: Page, targetURL: string, readiness: PageReadiness) {
        super(browserPage, readiness);
        this.browserPage = browserPage;
        this.targetURL = targetURL;
        this.tree = browserPage.locator('.typography-tree');
        this.inspector = browserPage.locator('.typography-inspector');
        this.readOnly = browserPage
            .locator('.builder-hierarchy-bar')
            .getByRole('status')
            .filter({ hasText: /^Только просмотр$/u });
        this.iosSize = this.inspector.getByRole('textbox', { name: 'Size iOS', exact: true });
        this.bodyMRow = this.tree.locator('button[data-style-key="body.m"][data-variant="normal"]');
        this.mutationControls = this.tree.or(this.inspector).getByRole('button', {
            name: /^(Создать|Добавить|Удалить|Переименовать|Убрать своё значение|Своё значение платформы)/u,
        });
    }

    async open(): Promise<void> {
        await this.readiness.run('Открытие типографики Viewer', async () => {
            await this.browserPage.goto(this.targetURL, { waitUntil: 'commit' });
            await this.readiness.waitFor('Типографика: готовность экрана', this.bodyM, {
                timeout: sectionReadyTimeoutMs,
            });
        });
    }
}
