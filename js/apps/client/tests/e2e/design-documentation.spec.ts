import { test, expect } from '../fixtures/versions.ts';
import { authenticate, authenticatedRequest } from '../helpers/authentication.ts';
import { randomUUID } from 'node:crypto';
import type { Page } from '@playwright/test';
import type { JournalActionDetailsDto, JournalActionPageDto } from '../helpers/versions.api.ts';

// Наполнение комплектных компонентов на локальном контуре может занимать больше 90 секунд.
test.use({ systemCreationTimeoutMs: 180_000 });

const source = '# Design\n\nFirst\n\nMiddle\n\nLast\n\n| A | B |\n| - | - |\n| 1 | 2 |\n';
const editor = (page: Page) => page.locator('.cm-content[contenteditable="true"]');
async function openEditor(page: Page) {
    await expect(editor(page)).toHaveCount(0);
    await page.getByRole('button', { name: 'Редактировать', exact: true }).click();
}
async function save(page: Page) {
    await page.getByRole('button', { name: 'Сохранить', exact: true }).click();
    await expect(page.getByRole('status').filter({ hasText: /^Сохранено/ })).toBeVisible();
    await openEditor(page);
}

test('design-documentation: две сессии, чистое слияние, ручной конфликт и обновление', async ({
    page,
    browser,
    environment,
    systems,
    createdSystem,
    setupSession,
    systemsApi,
}, info) => {
    const path = systems.systemURL(createdSystem.id) + '/documentation/design.md';
    const api = new URL(
        `api/projects/${systemsApi.projectId}/design-systems/${createdSystem.id}/documents/design`,
        environment.gatewayBaseURL,
    ).href;
    const initial = await (await authenticatedRequest(setupSession, api, 'GET', [200])).json();
    await authenticatedRequest(
        setupSession,
        api,
        'PUT',
        [200],
        { content: source, editToken: initial.editToken },
        randomUUID(),
    );
    const imageRequests: string[] = [];
    page.on('request', (request) => {
        if (request.url().includes('never-load-design-md.png')) imageRequests.push(request.url());
    });
    const secondSession = await authenticate(environment);
    const secondContext = await browser.newContext({ storageState: secondSession.storageState });
    try {
        const other = await secondContext.newPage();
        await page.goto(path);
        await openEditor(page);
        await other.goto(path);
        await openEditor(other);
        await expect(editor(page)).toContainText('First');
        await expect(editor(other)).toContainText('First');
        await editor(page).fill(source.replace('First', 'Mine'));
        await editor(other).fill(source.replace('Last', 'Remote'));
        await save(other);
        await save(page);
        await expect(editor(page)).toContainText('Mine');
        await expect(editor(page)).toContainText('Remote');
        await page.getByRole('button', { name: 'Показать предпросмотр', exact: true }).click();
        await expect(page.getByRole('table')).toBeVisible();
        await page.getByRole('button', { name: 'Скрыть предпросмотр', exact: true }).click();
        await other.reload();
        await openEditor(other);
        await expect(editor(other)).toContainText('Mine');
        const shared = source.replace('First', 'Mine').replace('Last', 'Remote');
        await editor(page).fill(shared.replace('Middle', 'Local conflict'));
        await editor(other).fill(shared.replace('Middle', 'Server conflict'));
        await save(other);
        await page.getByRole('button', { name: 'Сохранить', exact: true }).click();
        const dialog = page.getByRole('dialog', { name: 'Разрешить конфликты' });
        await expect(dialog).toBeVisible();
        expect(await dialog.evaluate((element) => element.contains(document.activeElement))).toBe(true);
        await dialog.getByRole('button', { name: 'Отмена', exact: true }).click();
        await expect(editor(page)).toContainText('Local conflict');
        await page.getByRole('button', { name: 'Сохранить', exact: true }).click();
        await dialog.getByRole('button', { name: 'Оставить мой', exact: true }).click();
        await page.screenshot({ path: info.outputPath('conflict.png') });
        await dialog.getByRole('button', { name: 'Сохранить результат', exact: true }).click();
        await expect(dialog).not.toBeVisible();
        await expect(page.getByRole('status').filter({ hasText: /^Сохранено/ })).toBeVisible();
        await page.reload();
        await openEditor(page);
        await expect(editor(page)).toContainText('Local conflict');
        await page.screenshot({ path: info.outputPath('documentation.png') });
        const saved = await (await authenticatedRequest(setupSession, api, 'GET', [200])).json();
        expect(saved.content).toContain('Local conflict');
        expect(saved.content).toContain('Remote');
        await editor(page).fill(saved.content.replace('Local conflict', 'Second local'));
        const apiCopy = await (await authenticatedRequest(setupSession, api, 'GET', [200])).json();
        await authenticatedRequest(
            setupSession,
            api,
            'PUT',
            [200],
            {
                content: saved.content.replace('Local conflict', 'Second server'),
                editToken: apiCopy.editToken,
            },
            randomUUID(),
        );
        await page.getByRole('button', { name: 'Сохранить', exact: true }).click();
        await expect(dialog).toBeVisible();
        await dialog.getByRole('button', { name: 'Оставить мой', exact: true }).click();
        const manual = saved.content.replace('Local conflict', 'Manual resolution');
        await dialog.getByRole('textbox', { name: 'Итоговый документ', exact: true }).fill(manual);
        const raced = await (await authenticatedRequest(setupSession, api, 'GET', [200])).json();
        await authenticatedRequest(
            setupSession,
            api,
            'PUT',
            [200],
            {
                content: saved.content.replace('Local conflict', 'Third server'),
                editToken: raced.editToken,
            },
            randomUUID(),
        );
        await dialog.getByRole('button', { name: 'Сохранить результат', exact: true }).click();
        await expect(dialog).toBeVisible();
        await expect(dialog.locator('pre').filter({ hasText: /^Manual resolution$/ })).toBeVisible();
        await dialog.getByRole('button', { name: 'Оставить мой', exact: true }).click();
        await dialog.getByRole('button', { name: 'Сохранить результат', exact: true }).click();
        await expect(page.getByRole('status').filter({ hasText: /^Сохранено/ })).toBeVisible();
        await openEditor(page);
        await editor(page).fill(manual + '\n![Forbidden](https://example.invalid/never-load-design-md.png)\n');
        await save(page);
        await page.getByRole('button', { name: 'Показать предпросмотр', exact: true }).click();
        await page.setViewportSize({ width: 600, height: 900 });
        await expect(page.getByRole('table')).toBeVisible();
        await page.screenshot({ path: info.outputPath('documentation-narrow.png') });
        expect(imageRequests).toEqual([]);
        const finalSource = await (await authenticatedRequest(setupSession, api, 'GET', [200])).json();
        await editor(page).fill('Unsaved navigation guard');
        page.once('dialog', async (prompt) => {
            expect(prompt.message()).toContain('несохранённые');
            await prompt.dismiss();
        });
        await page
            .locator('.builder-hierarchy-path')
            .getByRole('link', { name: /^Проект /u })
            .click();
        await expect(editor(page)).toContainText('Unsaved navigation guard');
        await editor(page).fill(finalSource.content);
        await expect(page.getByRole('button', { name: 'Сохранить', exact: true })).toBeDisabled();
        await info.attach('document.md', { body: finalSource.content, contentType: 'text/markdown' });
    } finally {
        await secondContext.close();
        await secondSession.close();
    }
});

test('design-documentation: Назад и Вперёд с несохранённым текстом', async ({
    page,
    systems,
    createdSystem,
    setupSession,
    systemsApi,
}) => {
    const overview = systems.systemURL(createdSystem.id);
    const documentation = overview + '/documentation/design.md';
    const api = systemsApi.url('/' + encodeURIComponent(createdSystem.id) + '/documents/design');
    const original = await (await authenticatedRequest(setupSession, api, 'GET', [200])).json();

    // Все три записи относятся к одной загрузке приложения: форма темы → документ → проект.
    const project = overview.slice(0, overview.lastIndexOf('/design-systems/'));
    await page.goto(overview);
    await page.getByRole('link', { name: 'Документация', exact: true }).click();
    await expect(page).toHaveURL(documentation);
    await page
        .locator('.builder-hierarchy-path')
        .getByRole('link', { name: /^Проект /u })
        .click();
    await expect(page).toHaveURL(project);
    await page.goBack();
    await expect(page).toHaveURL(documentation);
    await openEditor(page);

    const draft = 'Unsaved text for browser history';
    await editor(page).fill(draft);
    const tryHistory = async (direction: 'back' | 'forward', accept: boolean) => {
        const [prompt] = await Promise.all([
            page.waitForEvent('dialog', { timeout: 10_000 }).then(async (dialog) => {
                if (accept) await dialog.accept();
                else await dialog.dismiss();
                return dialog;
            }),
            page.evaluate((method) => window.history[method](), direction),
        ]);
        expect(prompt.type()).toBe('confirm');
        expect(prompt.message()).toContain('несохранённые изменения DESIGN.md');
    };

    for (const direction of ['back', 'forward'] as const) {
        await tryHistory(direction, false);
        await expect(page).toHaveURL(documentation);
        await expect(editor(page)).toContainText(draft);
    }

    await tryHistory('back', true);
    await expect(page).toHaveURL(overview + '/themes/new');
    await page.goForward();
    await expect(page).toHaveURL(documentation);
    await openEditor(page);
    await expect(editor(page)).not.toContainText(draft);

    await editor(page).fill(draft);
    await tryHistory('forward', true);
    await expect(page).toHaveURL(project);
    const after = await (await authenticatedRequest(setupSession, api, 'GET', [200])).json();
    expect(after).toMatchObject({ content: original.content, editToken: original.editToken });
});

test('design-documentation: публикация при вводе, явный перенос, история и откат', async ({
    page,
    environment,
    systems,
    createdSystem,
    setupSession,
    systemsApi,
    versionsApi,
    initialTheme,
}, info) => {
    expect(initialTheme.id).toBeTruthy();
    const path = systems.systemURL(createdSystem.id) + '/documentation/design.md';
    const root = new URL(
        `api/projects/${systemsApi.projectId}/design-systems/${createdSystem.id}`,
        environment.gatewayBaseURL,
    ).href;
    let settings = await (await authenticatedRequest(setupSession, root + '/core-settings', 'GET', [200])).json();
    for (const platform of ['compose', 'web']) {
        const releases = await (
            await authenticatedRequest(
                setupSession,
                root + '/core-releases?platform=' + platform + '&channel=dev',
                'GET',
                [200],
            )
        ).json();
        expect(releases.length, 'Комплектный Core для ' + platform).toBeGreaterThan(0);
        settings = await (
            await authenticatedRequest(
                setupSession,
                root + '/core-settings/' + platform,
                'PUT',
                [200],
                {
                    channel: 'dev',
                    releaseId: releases[0].releaseId,
                    expectedDraftId: settings.context.draftId,
                    expectedCoreSelectionRevision: settings.context.coreSelectionRevision,
                },
                randomUUID(),
            )
        ).json();
    }
    // Документ независим от компонентов. Удаляем несовместимый комплектный компонент только в своей тестовой ДС.
    let compatibility = await (
        await authenticatedRequest(setupSession, root + '/compatibility?limit=200', 'GET', [200])
    ).json();
    const componentIds = new Set<string>(
        compatibility.items
            .filter((item: { severity: string }) => item.severity === 'blocking')
            .map((item: { location: { componentId: string } }) => item.location.componentId),
    );
    const bindings = await (
        await authenticatedRequest(setupSession, root + '/design-system-components', 'GET', [200])
    ).json();
    for (const componentId of componentIds) {
        await authenticatedRequest(
            setupSession,
            root +
                '/design-system-components/' +
                bindings.find((item: { componentId: string }) => item.componentId === componentId).id,
            'DELETE',
            [200],
        );
    }
    compatibility = await (await authenticatedRequest(setupSession, root + '/compatibility', 'GET', [200])).json();
    expect(compatibility.blockingCount).toBe(0);
    await page.goto(path);
    await openEditor(page);
    await expect(editor(page)).toContainText('Принципы');
    await editor(page).fill(source);
    await save(page);
    await editor(page).fill(source + '\nLate input\n');
    const version = await versionsApi.publish('0.1.0', 'Documentation boundary');
    await page.getByRole('button', { name: 'Сохранить', exact: true }).click();
    const move = page.getByRole('dialog', { name: 'Документ изменился' });
    await expect(move).toBeVisible();
    await move.getByRole('button', { name: 'Перенести правки', exact: true }).click();
    await expect(move).not.toBeVisible();
    await expect(page.getByRole('status').filter({ hasText: /^Сохранено/ })).toBeVisible();
    await openEditor(page);
    await expect(editor(page)).toContainText('Late input');
    const actions = (await (
        await authenticatedRequest(setupSession, root + '/changes/actions?source=documentation', 'GET', [200])
    ).json()) as JournalActionPageDto;
    expect(actions.items).toHaveLength(1);
    const action = actions.items[0]!;
    expect(action.entityType).toBe('design-document');
    const details = (await (
        await authenticatedRequest(
            setupSession,
            root + '/changes/actions/' + encodeURIComponent(action.actionId) +
                '?snapshot=' + encodeURIComponent(actions.snapshot),
            'GET',
            [200],
        )
    ).json()) as JournalActionDetailsDto;
    expect(details.actionId).toBe(action.actionId);
    const change = details.items.find((item) => item.entityType === 'design-document');
    expect(change).toBeDefined();
    const historical = await (
        await authenticatedRequest(setupSession, root + '/documents/design?versionId=' + version.id, 'GET', [200])
    ).json();
    expect(historical.content).toBe(source);
    expect(historical.readOnly).toBe(true);
    await page.goto(path + '?version=' + version.version);
    await expect(page.getByText('Только чтение', { exact: true })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Design', exact: true })).toBeVisible();
    await expect(editor(page)).toHaveCount(0);
    await page.screenshot({ path: info.outputPath('published-document.png') });
    await page.goto(systems.systemURL(createdSystem.id) + '?version=' + version.version);
    await page.getByTestId('editor-nav-documentation').click();
    await expect(page.getByText('Только чтение', { exact: true })).toBeVisible();
    const staleBeforeRevert = await (
        await authenticatedRequest(setupSession, root + '/documents/design', 'GET', [200])
    ).json();
    const response = await authenticatedRequest(
        setupSession,
        versionsApi.revertByAddressURL(),
        'POST',
        [200],
        {
            draftId: (await (await authenticatedRequest(setupSession, root, 'GET', [200])).json()).draftId,
            targets: [
                {
                    entityType: 'design-document',
                    entityId: change!.entityId,
                    expectedRevision: change!.editRevision,
                },
            ],
        },
        randomUUID(),
    );
    expect(response.status).toBe(200);
    const staleWrite = await authenticatedRequest(
        setupSession,
        root + '/documents/design',
        'PUT',
        [409],
        {
            content: 'Stale text must not replace the revert',
            editToken: staleBeforeRevert.editToken,
        },
        randomUUID(),
    );
    expect((await staleWrite.json()).code).toBe('DOCUMENT_EDIT_CONFLICT');
    await page.goto(path);
    await openEditor(page);
    await expect(editor(page)).toContainText('Middle');
    await expect(editor(page)).not.toContainText('Late input');
    await page.screenshot({ path: info.outputPath('reverted-document.png') });
    await info.attach('boundaries.json', {
        body: JSON.stringify({
            publishedVersion: version.id,
            historicalSource: historical.content,
            restoredSource: (
                await (await authenticatedRequest(setupSession, root + '/documents/design', 'GET', [200])).json()
            ).content,
        }),
        contentType: 'application/json',
    });
    await page.getByRole('button', { name: 'Цветовые токены', exact: true }).click();
    await expect(page.getByTestId('editor-nav-documentation')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Имя токена', exact: true })).toBeVisible({ timeout: 30_000 });
    await page.screenshot({ path: info.outputPath('adjacent-token-editor.png') });
    await page.getByTestId('editor-nav-documentation').click();
    await openEditor(page);
    await expect(editor(page)).toContainText('Middle');
});
