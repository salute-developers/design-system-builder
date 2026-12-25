import { systemCreationResponseTimeoutMs, systemCreationSettlementTimeoutMs } from '../config/timeouts.ts';
import { within } from '../helpers/pending-mutation.ts';
import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';
import { designSystem } from '../helpers/design-system.api.ts';
import type { DesignSystemApi, DesignSystem } from '../helpers/design-system.api.ts';
import type { SystemTestData } from '../helpers/test-data.ts';
import type { DesignSystemsPage } from '../pages/design-systems.page.ts';

export class DesignSystemSteps {
    private readonly page: Page;
    private readonly systems: DesignSystemsPage;
    private readonly api: DesignSystemApi;
    private readonly data: SystemTestData;
    constructor(page: Page, systems: DesignSystemsPage, api: DesignSystemApi, data: SystemTestData) {
        this.page = page;
        this.systems = systems;
        this.api = api;
        this.data = data;
    }

    create(): Promise<DesignSystem> {
        return test.step('Owner создаёт дизайн-систему через UI', async () => {
            await this.systems.openCatalog();
            await this.systems.createLink.click();
            await this.systems.nameInput.fill(this.data.name);
            const observed = this.page
                .waitForResponse(
                    (response) => response.url() === this.api.url() && response.request().method() === 'POST',
                    { timeout: systemCreationSettlementTimeoutMs },
                )
                .then(async (response) => {
                    expect([201, 202]).toContain(response.status());
                    const body = await response.json();
                    const raw: unknown = response.status() === 201 ? body : await this.awaitCreation(body);
                    this.data.register(raw); // Подтверждённый ID сохраняется до полной проверки DTO.
                    const system = designSystem(raw);
                    expect(system.isTechnical, 'UI должен создать обычную систему').toBe(false);
                    return system;
                });
            this.data.observeCreation(observed);
            this.data.creationAttempted();
            // Ошибка лимита UI не отменяет observer: fixture отдельно подтвердит поздний результат.
            const [creation, action] = await Promise.allSettled([
                within(observed, systemCreationResponseTimeoutMs, 'UI-создание ДС превысило лимит 30 секунд.'),
                this.systems.createButton.click(),
            ]);
            if (creation.status === 'rejected') {
                if (action.status === 'rejected')
                    throw new AggregateError(
                        [action.reason, creation.reason],
                        'Не удалось завершить UI-создание системы.',
                        { cause: action.reason },
                    );
                throw creation.reason;
            }
            if (action.status === 'rejected') throw action.reason;
            return creation.value;
        });
    }
    private async awaitCreation(operation: { id: string; state: string; system?: unknown }): Promise<unknown> {
        const url = this.api.url('/creation-operations/' + encodeURIComponent(operation.id));
        while (operation.state === 'pending' || operation.state === 'running') {
            const response = await this.page.waitForResponse(
                (result) => result.url() === url && result.request().method() === 'GET',
                { timeout: systemCreationSettlementTimeoutMs },
            );
            expect(response.status()).toBe(200);
            operation = await response.json();
        }
        expect(operation.state).toBe('succeeded');
        return operation.system;
    }
    reload(id: string): Promise<DesignSystem> {
        return test.step('Полная перезагрузка получает свежий GET системы', async () => {
            const observed = this.page.waitForResponse(
                (response) =>
                    response.url() === this.api.url('/' + encodeURIComponent(id)) &&
                    response.request().method() === 'GET',
                { timeout: 15000 },
            );
            const [response] = await Promise.all([observed, this.page.reload({ waitUntil: 'commit' })]);
            expect(response.status()).toBe(200);
            expect(response.fromServiceWorker()).toBe(false);
            return designSystem(await response.json());
        });
    }
    reopen(name: string): Promise<void> {
        return test.step('Owner повторно открывает систему из каталога', async () => {
            await this.systems.openCatalog();
            await this.systems.card(name).click();
        });
    }
}
