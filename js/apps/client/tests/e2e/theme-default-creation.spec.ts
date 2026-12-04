import { test, expect } from '../fixtures/role-themes.ts';
import { sectionReadyTimeoutMs } from '../config/timeouts.ts';

test.use({ memberRole: 'editor' });

test(
    'PLASMABLDR-T767: PROJ-UI-032 Первая тема: Malachite по умолчанию и нормализация имени',
    { annotation: { type: 'zephyr', description: 'PLASMABLDR-T767' } },
    async ({ page, systems, createdSystem, themesApi, tokenValues, createTheme, pendingMutation, pageReadiness }) => {
        expect(await themesApi.list(), 'Первая тема создаётся в пустой ДС').toEqual([]);
        const systemURL = systems.systemURL(createdSystem.id);
        await test.step('Editor открывает форму с Malachite по умолчанию', async () => {
            await pageReadiness.run('Каталог исходных тем и форма создания', async () => {
                await page.goto(systemURL, { waitUntil: 'commit' });
                await pageReadiness.waitFor('Пустой каталог тем готов', systems.emptyThemes, {
                    timeout: sectionReadyTimeoutMs,
                });
                await createTheme.openFromCatalog();
            });
            await expect(page.getByRole('button', { name: 'Malachite', exact: true })).toHaveClass(/\bselected\b/u);
            await expect(
                page
                    .getByRole('group', { name: 'Режим превью', exact: true })
                    .getByRole('button', { name: 'Dark', exact: true }),
            ).toHaveClass(/\bis-active\b/u);
            await expect(page.getByRole('radiogroup', { name: 'Исходная тема', exact: true })).toHaveCount(0);
            await createTheme.nameInput.fill('  My   Theme  ');
        });
        const themeId = await test.step('Создать одну тему с нормализованным именем', async () => {
            const response = await pendingMutation.run(
                (response) => response.url() === themesApi.createURL && response.request().method() === 'POST',
                () => createTheme.createButton.click(),
                'Создание Malachite',
                30_000,
            );
            expect(response.status()).toBe(201);
            expect(response.request().postDataJSON()).toMatchObject({ name: 'My Theme', profile: 'malachite' });
            const raw: unknown = await response.json();
            expect(raw).toMatchObject({
                id: expect.stringMatching(/\S/u),
                designSystemId: createdSystem.id,
                name: 'My Theme',
                colorConfig: { profile: 'malachite' },
            });
            return (raw as { id: string }).id;
        });
        await test.step('Редактор и Light/Dark инициализированы и сохраняются после reload', async () => {
            const url = systemURL + '/themes/' + encodeURIComponent(themeId) + '/colors';
            const ready = page.getByRole('main').getByText('Text & Icons', { exact: true });
            await pageReadiness.run('Редактор созданной Malachite', () =>
                expect(ready).toBeVisible({ timeout: 30_000 }),
            );
            await expect(page).toHaveURL(url);
            await page.reload({ waitUntil: 'commit' });
            await pageReadiness.run('Malachite после reload', () => expect(ready).toBeVisible({ timeout: 30_000 }));
            await expect(page).toHaveURL(url);
            const detail = await themesApi.get(themeId);
            expect(detail).toMatchObject({ id: themeId, name: 'My Theme', colorConfig: { profile: 'malachite' } });
            const accent = (await tokenValues.definitions()).filter((token) => token.name === 'text.default.accent');
            expect(accent).toHaveLength(1);
            const colors = (await tokenValues.values(themeId, 'color')).filter(
                (value) => value.tokenId === accent[0]!.id && value.platform === 'web',
            );
            expect(colors.map((value) => value.mode).sort()).toEqual(['dark', 'light']);
            // Стандартный профиль хранит одноэлементный массив; CT-BASE отдельно сохраняет строку HEX.
            for (const value of colors) expect(value.value).toEqual([expect.stringMatching(/^#[0-9A-F]{6,8}$/iu)]);
            expect(new URL(page.url()).searchParams.has('versionId')).toBe(false);
            expect(detail).not.toHaveProperty('versionId');
        });
        await test.step('В списке появилась только одна новая тема My Theme', async () => {
            await page
                .getByRole('navigation', { name: 'Навигация темы', exact: true })
                .getByRole('link', { name: createdSystem.name, exact: true })
                .click();
            await expect(systems.card('My Theme')).toBeVisible();
            // Каталог и редактор используют общий кэш тем; серверный результат проверяем независимым чтением.
            const after = await themesApi.list();
            expect(after).toHaveLength(1);
            expect(after).toEqual(
                expect.arrayContaining([
                    expect.objectContaining({ id: themeId, designSystemId: createdSystem.id, name: 'My Theme' }),
                ]),
            );
            await expect(systems.card('My Theme')).toHaveCount(1);
        });
    },
);
