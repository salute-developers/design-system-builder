import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { useState } from 'react';
import { MemoryRouter, Outlet, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AxiosError, type AxiosResponse } from 'axios';

const operations = vi.hoisted(() => ({
    compatibility: vi.fn(),
    listChanges: vi.fn(),
    listActions: vi.fn(),
    actionDetails: vi.fn(),
    revertAction: vi.fn(),
    revertDraft: vi.fn(),
    listJournalTokens: vi.fn(),
    listPalette: vi.fn(),
    listProjectActorLabels: vi.fn(),
    listVersions: vi.fn(),
    getDesignSystem: vi.fn(),
    revertChange: vi.fn(),
    revertChanges: vi.fn(),
    publish: vi.fn(),
    waitForDraftAutosaveIdle: vi.fn(),
    reloadEditor: vi.fn(),
    refreshChanges: vi.fn(),
    planSelectionRevert: vi.fn(),
    revertSelection: vi.fn(),
}));

vi.mock('../../api/versionJournalRepository', () => ({ versionJournalRepository: operations }));
vi.mock('../../api/tokenRepository', () => ({
    tokenRepository: { listDefinitions: operations.listJournalTokens, listPalette: operations.listPalette },
}));

vi.mock('../../api/draftAutosaveActivity', async (importOriginal) => {
    const actual = await importOriginal<typeof import('../../api/draftAutosaveActivity')>();
    return { ...actual, waitForDraftAutosaveIdle: operations.waitForDraftAutosaveIdle };
});

vi.mock('../../hooks/useCoreCompatibility', () => ({
    useCoreCompatibility: operations.compatibility,
}));

import { clearDsReadBoundaries, rememberDsReadBoundary } from '../../api/dsReadBoundary';
import { deriveNative } from '../../modules/colorTokens/domain';
import { presentJournal } from '../../features/versionJournal/journalPresenter';
import type { DraftChangeDto, EditorContextKey } from '../../api/editorContracts';
import type { JournalActionDto, JournalActionPageDto } from '../../api/journalActionContracts';
import { DesignSystemChangesPage, DesignSystemVersionsPage } from './VersionJournalPages';

const context = { projectId: 'project-1', designSystemId: 'ds-1', tenantId: 'tenant-1' };
const designSystem = {
    getComponentsData: () => [],
    getParameters: () => ({ readOnly: false }),
};
const change = {
    changeId: 'change-1',
    versionId: 'draft-1',
    entityType: 'token',
    entityId: 'token-1',
    operation: 'updated' as const,
    changedPaths: ['/display_name'],
    previousValue: { display_name: 'Старое название' },
    currentValue: { display_name: 'Новое название' },
    actorId: 'user-1',
    changedAt: '2026-10-16T10:00:00Z',
    editRevision: 7,
    parameterRevertSupported: true,
};
const token = {
    id: 'token-1',
    designSystemId: 'ds-1',
    name: 'text.body.fontSize',
    type: 'typography' as const,
    displayName: 'Размер текста',
    description: null,
    enabled: true,
};

const ComponentDestination = () => (
    <p data-testid="problem-destination">
        {useLocation().pathname}
        {useLocation().search}
    </p>
);

const renderPage = (page: 'changes' | 'versions', initial = page) =>
    render(
        <MemoryRouter initialEntries={[`/projects/project-1/design-systems/ds-1/themes/tenant-1/${initial}`]}>
            <Routes>
                <Route
                    path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                    element={
                        <Outlet
                            context={{
                                designSystem,
                                editorContext: context,
                                updated: {},
                                reload: operations.reloadEditor,
                                refreshChanges: operations.refreshChanges,
                            }}
                        />
                    }
                >
                    <Route path="changes" element={<DesignSystemChangesPage />} />
                    <Route path="versions" element={<DesignSystemVersionsPage />} />
                    <Route path="components/:componentName" element={<ComponentDestination />} />
                    <Route path="validation" element={<ComponentDestination />} />
                    <Route path="typography" element={<div>Редактор типографики</div>} />
                </Route>
            </Routes>
        </MemoryRouter>,
    );

beforeEach(() => {
    clearDsReadBoundaries();
    localStorage.clear();
    Object.values(operations).forEach((operation) => operation.mockReset());
    operations.compatibility.mockReturnValue({
        report: { context: { coreSelectionRevision: 7 }, blockingCount: 0, warningCount: 0, items: [] },
        reload: vi.fn(),
    });
    operations.listChanges.mockResolvedValue([change]);
    const details = new Map<string, DraftChangeDto[]>();
    operations.listActions.mockImplementation(async (readContext: EditorContextKey, options = {}) => {
        const changes = await operations.listChanges(readContext, options.signal);
        const tokens = await operations.listJournalTokens();
        const palette = changes.some((value) => value.previousValue?.palette_id || value.currentValue?.palette_id)
            ? await operations.listPalette() : [];
        const rows = presentJournal({ changes, tokens, components: [], actorLabels: {}, context: readContext, palette });
        const items: JournalActionDto[] = rows.map((row) => {
            details.set(row.key, row.changes);
            const first = row.changes[0];
            const preview = row.changedFields.find((field) => field.path.startsWith('/value'));
            return {
                actionId: row.key, grouped: false, entityType: first.entityType, entityId: first.entityId,
                path: row.revertPaths ? row.changedFields[0]?.path ?? null : null, sources: [row.source],
                revertPaths: row.revertPaths,
                actorId: row.actorId, changedAt: row.changedAt, operation: row.operation,
                subject: Object.fromEntries(Object.entries(first.currentValue ?? first.previousValue ?? {})
                    .filter(([key]) => key !== 'value')),
                preview: preview ? {
                    path: preview.path, before: preview.before, after: preview.after,
                    label: tokens.some((token) => ['color', 'gradient'].includes(token.type)) ? preview.label.replace(/ · (Светлый режим|Темный режим)$/, '') : null,
                } : null,
            };
        });
        return {
            items: options.source ? items.filter((item) => item.sources.includes(options.source)) : items,
            context: { designSystemId: 'ds-1', draftId: 'draft-1', draftRevision: 7 }, snapshot: 'draft-1/7',
            summary: {
                total: items.length,
                sources: Object.fromEntries(['themes', 'palette', 'colors', 'typography', 'sizes', 'components']
                    .map((source) => [source, items.filter((item) => item.sources.includes(source)).length])),
            },
        };
    });
    operations.actionDetails.mockImplementation(async (_context, id, snapshot) => ({
        actionId: id, snapshot, context: { designSystemId: 'ds-1', draftId: 'draft-1', draftRevision: 7 },
        items: details.get(id) ?? [], fingerprint: null,
    }));
    operations.listJournalTokens.mockResolvedValue([token]);
    operations.listProjectActorLabels.mockResolvedValue({ 'user-1': 'Анна' });
    operations.listVersions.mockResolvedValue([]);
    operations.getDesignSystem.mockResolvedValue({ draftId: 'draft-1', draftRevision: 7 });
    operations.revertChange.mockImplementation(async (readContext, value, paths) =>
        paths?.length ? {} : operations.revertChanges(readContext, [value]));
    operations.revertChanges.mockResolvedValue({});
    operations.refreshChanges.mockResolvedValue(undefined);
    operations.publish.mockResolvedValue({
        id: 'version-1',
        designSystemId: 'ds-1',
        sequenceNumber: 1,
        revision: 7,
        version: '0.1.0',
        changelog: 'Первая версия',
        publishedAt: '2026-10-16T11:00:00Z',
    });
    operations.waitForDraftAutosaveIdle.mockResolvedValue(undefined);
    operations.reloadEditor.mockResolvedValue(undefined);
});

afterEach(() => {
    cleanup();
    clearDsReadBoundaries();
});

describe('DesignSystemChangesPage', () => {
    it('показывает Markdown из адресных подробностей нового источника документации', async () => {
        operations.listActions.mockResolvedValue({
            snapshot: 'draft-1/7', context: { designSystemId: 'ds-1', draftId: 'draft-1', draftRevision: 7 },
            items: [{
                actionId: 's_document', grouped: false, entityType: 'design-document', entityId: 'document',
                path: null, sources: ['documentation'], changedAt: change.changedAt, operation: 'updated',
                subject: { name: 'design.md' },
            }],
            summary: { total: 1, sources: { documentation: 1 } },
        });
        operations.actionDetails.mockResolvedValue({
            actionId: 's_document', snapshot: 'draft-1/7', context: {},
            items: [{
                ...change, entityType: 'design-document', entityId: 'document', changedPaths: ['/content'],
                previousValue: { content: 'Old document' }, currentValue: { content: 'New document' },
            }],
        });
        renderPage('changes');
        const comparison = await screen.findByLabelText('Сравнение исходного Markdown');
        expect(within(comparison).getByText('Old document')).toBeVisible();
        expect(within(comparison).getByText('New document')).toBeVisible();
        expect(operations.actionDetails).toHaveBeenCalledWith(
            context, 's_document', 'draft-1/7', expect.anything(),
        );
    });

    it('при отказе журнала после неизвестного результата блокирует отмену и повторяет только чтения', async () => {
        operations.revertChanges.mockRejectedValueOnce(new Error('response lost after commit'));
        operations.listChanges
            .mockResolvedValueOnce([change])
            .mockRejectedValueOnce(new Error('offline'))
            .mockResolvedValueOnce([]);
        renderPage('changes');
        fireEvent.click(await screen.findByRole('button', { name: /^Отменить изменение:/ }));
        const retry = await screen.findByRole('button', { name: 'Повторить загрузку данных' });
        expect(screen.getByRole('button', { name: /^Отменить изменение:/ })).toBeDisabled();
        expect(screen.getByRole('button', { name: 'Перейти к источнику' })).toBeDisabled();
        fireEvent.click(retry);
        await screen.findByText(/Неопубликованных изменений нет/);
        expect(operations.revertChanges).toHaveBeenCalledTimes(1);
        expect(operations.listChanges).toHaveBeenCalledTimes(3);
        expect(operations.refreshChanges).toHaveBeenCalledTimes(2);
    });

    it('ждёт обновления предметных данных после отмены, не разрешая переход к старому источнику', async () => {
        let finish!: () => void;
        operations.refreshChanges.mockReturnValue(
            new Promise<void>((resolve) => {
                finish = resolve;
            }),
        );
        renderPage('changes');
        const undo = await screen.findByRole('button', { name: /^Отменить изменение:/ });
        fireEvent.click(undo);
        await waitFor(() => expect(operations.refreshChanges).toHaveBeenCalledWith([change], undefined));
        expect(screen.getByRole('button', { name: 'Перейти к источнику' })).toBeDisabled();
        expect(operations.listChanges).toHaveBeenCalledTimes(1);
        finish();
        await waitFor(() => expect(operations.listChanges).toHaveBeenCalledTimes(2));
        expect(screen.getByRole('button', { name: 'Перейти к источнику' })).toBeEnabled();
    });
    it('после сбоя обновления повторяет только чтение, а не уже выполненную отмену', async () => {
        operations.refreshChanges.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce(undefined);
        renderPage('changes');
        fireEvent.click(await screen.findByRole('button', { name: /^Отменить изменение:/ }));
        const retry = await screen.findByRole('button', { name: 'Повторить загрузку данных' });
        expect(screen.getByRole('button', { name: 'Перейти к источнику' })).toBeDisabled();
        fireEvent.click(retry);
        await waitFor(() =>
            expect(screen.queryByRole('button', { name: 'Повторить загрузку данных' })).not.toBeInTheDocument(),
        );
        expect(operations.revertChanges).toHaveBeenCalledTimes(1);
        expect(operations.refreshChanges).toHaveBeenCalledTimes(2);
    });
    it('сохраняет список на экране до получения обновлённого журнала после отмены', async () => {
        let completeReload: ((changes: (typeof change)[]) => void) | undefined;
        const response = new Promise<(typeof change)[]>((resolve) => {
            completeReload = resolve;
        });
        operations.listChanges.mockResolvedValueOnce([change]).mockReturnValueOnce(response);
        renderPage('changes');
        fireEvent.click(await screen.findByRole('button', { name: 'Отменить изменение: Типографика: Размер текста' }));
        await waitFor(() => expect(operations.listChanges).toHaveBeenCalledTimes(2));

        expect(screen.getAllByText('Типографика: Размер текста').length).toBeGreaterThan(0);
        expect(screen.queryByText('Загрузка журнала…')).not.toBeInTheDocument();
        completeReload?.([]);
        expect(await screen.findByText(/Неопубликованных изменений нет/)).toBeInTheDocument();
    });

    it('отменяет изменение кнопкой непосредственно в строке списка', async () => {
        renderPage('changes');
        const undo = await screen.findByRole('button', { name: 'Отменить изменение: Типографика: Размер текста' });
        fireEvent.click(undo);
        await waitFor(() => expect(operations.revertChanges).toHaveBeenCalledWith(context, [change]));
        expect(operations.revertChanges).toHaveBeenCalledTimes(1);
    });

    it('показывает счётчики только непустых фильтров и склоняет количество изменений', async () => {
        renderPage('changes');
        await screen.findByText('1 изменение');
        const filters = screen.getByRole('complementary', { name: 'Фильтры журнала' });
        expect(within(filters).queryByText('Область')).not.toBeInTheDocument();
        expect(within(filters).getByText('Черновик изменений').parentElement).not.toHaveTextContent('1');
        expect(within(filters).getByRole('button', { name: 'Все изменения 1' })).toBeInTheDocument();
        expect(within(filters).getByRole('button', { name: 'Типографика 1' })).toBeInTheDocument();
        expect(within(filters).getByRole('button', { name: 'Палитра' })).not.toHaveTextContent('0');
        expect(within(filters).getByRole('button', { name: 'Темы' })).not.toHaveTextContent('0');
    });

    it('отменяет платформу отдельно, не отправляя отмену остальных платформ', async () => {
        const web = {
            ...change,
            changeId: 'web',
            entityId: 'web-value',
            entityType: 'token-value',
            changedPaths: ['/value'],
            previousValue: { token_id: token.id, platform: 'web', value: 14 },
            currentValue: { token_id: token.id, platform: 'web', value: 16 },
        };
        const ios = {
            ...web,
            changeId: 'ios',
            entityId: 'ios-value',
            previousValue: { ...web.previousValue, platform: 'ios' },
            currentValue: { ...web.currentValue, platform: 'ios' },
        };
        operations.listChanges.mockResolvedValue([web, ios]);
        renderPage('changes');
        fireEvent.click(
            await screen.findByRole('button', {
                name: 'Отменить изменение: Типографика: Размер текста · Значение · iOS',
            }),
        );
        await waitFor(() => expect(operations.revertChange).toHaveBeenCalledTimes(1));
        expect(operations.revertChange).toHaveBeenCalledWith(context, ios, ['/value']);
    });

    it('показывает прежнее и текущее значение в строке после первого и повторного изменения своего радиуса', async () => {
        const radius = { ...token, type: 'shape', name: 'round.m', displayName: 'Round M' };
        const address = { token_id: radius.id, platform: 'ios', mode: null };
        operations.listJournalTokens.mockResolvedValue([radius]);
        for (const current of [12, 16]) {
            operations.listChanges.mockResolvedValueOnce([
                {
                    ...change,
                    entityType: 'token-value',
                    changedPaths: ['/overridden', '/value'],
                    previousValue: { ...address, value: [8], overridden: false },
                    currentValue: { ...address, value: current, overridden: true },
                },
            ]);
            const page = renderPage('changes');
            const row = await screen.findByRole('button', { name: /^Радиус: Round M/ });
            expect(within(row).getByText('8')).toBeVisible();
            expect(within(row).getByText(String(current))).toBeVisible();
            expect(row).toHaveAccessibleName(new RegExp(`8 → ${current}$`));
            const details = screen.getByRole('complementary', { name: 'Подробности изменения' });
            expect(within(details).getByText('Нет')).toBeVisible();
            expect(within(details).getByText('Да')).toBeVisible();
            page.unmount();
        }
    });

    it('показывает значения цветового токена свотчами и подписями редактора, а не CSS и путями слоёв', async () => {
        const color = { ...token, id: 'color-1', name: 'text.default.accent', type: 'gradient' as const };
        color.displayName = 'Акцент';
        const conic = 'conic-gradient(from 0deg at 45% 50%, [general.green.400] 0%, [general.blue.500] 100%)';
        const value = (changeId: string, previousValue: object, currentValue: object) => ({
            ...change,
            changeId,
            entityId: `${changeId}-value`,
            entityType: 'token-value',
            changedPaths: ['/palette_id', '/value'],
            previousValue: { token_id: color.id, mode: 'dark', palette_id: null, ...previousValue },
            currentValue: { token_id: color.id, mode: 'dark', palette_id: null, ...currentValue },
        });
        operations.listJournalTokens.mockResolvedValue([color]);
        operations.listPalette.mockResolvedValue([
            { id: 'palette-1', type: 'general', shade: 'green', saturation: 600 },
        ]);
        operations.listChanges.mockResolvedValue([
            value(
                'ios',
                { platform: 'ios', value: ['[general.green.400]'] },
                { platform: 'ios', value: deriveNative([conic], 'ios') },
            ),
            value(
                'web',
                { platform: 'web', palette_id: 'palette-1', value: null },
                { platform: 'web', value: ['[general.green.700]'] },
            ),
        ]);
        renderPage('changes');
        const rows = await screen.findAllByRole('button', { name: /^Градиент: Акцент/ });
        const inspector = () => screen.getByRole('complementary', { name: 'Подробности изменения' });

        for (const [index, expected] of [
            ['iOS', 'Вид значения · Темный режим', 'Green 400', 'Конический · 0°'],
            ['Web', 'Цвет · Темный режим', 'Green 600', 'Green 700'],
        ].entries()) {
            fireEvent.click(rows[index]);
            await waitFor(() => expected.forEach((text) => expect(inspector()).toHaveTextContent(text)));
        }
        // Свотч градиента — CSS-градиент со ссылками стопов, раскрытыми по палитре.
        fireEvent.click(rows[0]);
        await waitFor(() => expect(inspector().innerHTML).toContain('background: conic-gradient(from 0deg at 45% 50%, rgb(36, 178, 62) 0%'));
        expect(document.body.textContent).not.toMatch(/\[general|gradient\(|Слой|Параметр|Не задано/);
        expect(operations.listPalette).toHaveBeenCalledWith(context, expect.anything());
    });

    it('отменяет стоп градиента платформы его путём, а смену вида — только записью целиком', async () => {
        const color = { ...token, id: 'color-1', name: 'text.default.accent', type: 'gradient' as const };
        color.displayName = 'Акцент';
        const linear = 'linear-gradient(45deg, #FFFFFF 0%, [general.teal.400] 100%)';
        const record = (changeId: string, platform: string, previous: string, current: string) => ({
            ...change,
            changeId,
            entityId: `${changeId}-value`,
            entityType: 'token-value',
            changedPaths: ['/value'],
            previousValue: { token_id: color.id, mode: 'dark', platform, value: deriveNative([previous], 'ios') },
            currentValue: { token_id: color.id, mode: 'dark', platform, value: deriveNative([current], 'ios') },
        });
        const stop = record('stop', 'ios', linear, linear.replace('[general.teal.400]', '[general.blue.500]'));
        const kind = record('kind', 'android', '[general.green.400]', linear);
        operations.listJournalTokens.mockResolvedValue([color]);
        operations.listChanges.mockResolvedValue([stop, kind]);
        renderPage('changes');

        fireEvent.click(
            await screen.findByRole('button', {
                name: 'Отменить изменение: Градиент: Акцент · Стоп 2 · цвет · Темный режим · iOS',
            }),
        );
        await waitFor(() => expect(operations.revertChange).toHaveBeenCalledWith(context, stop, ['/value/0/colors/1']));
        fireEvent.click(await screen.findByRole('button', { name: 'Отменить изменение: Градиент: Акцент · Android' }));
        await waitFor(() => expect(operations.revertChanges).toHaveBeenCalledWith(context, [kind]));
        expect(operations.revertChange.mock.calls.filter((call) => call[2]?.length)).toHaveLength(1);
        expect(operations.revertChanges).toHaveBeenCalledTimes(1);
    });

    it('отменяет выбранный параметр типографики отдельным запросом', async () => {
        const typography = {
            ...change,
            entityType: 'token-value',
            changedPaths: ['/value'],
            previousValue: { token_id: token.id, platform: 'web', value: [{ fontSize: '1rem', lineHeight: '1.5rem' }] },
            currentValue: {
                token_id: token.id,
                platform: 'web',
                value: [{ fontSize: '1.125rem', lineHeight: '1.75rem' }],
            },
        };
        operations.listChanges.mockResolvedValue([typography]);
        renderPage('changes');
        const undo = await screen.findByRole('button', {
            name: 'Отменить изменение: Типографика: Размер текста · Font size · Web',
        });
        const row = screen.getByRole('button', { name: /^Типографика:.*Font size · Web/ });
        expect(within(row).getByText('16')).toBeVisible();
        expect(within(row).getByText('18')).toBeVisible();
        expect(
            screen.getByRole('button', { name: 'Отменить изменение: Типографика: Размер текста · Line height · Web' }),
        ).toBeInTheDocument();
        fireEvent.click(undo);
        await waitFor(() =>
            expect(operations.revertChange).toHaveBeenCalledWith(context, typography, ['/value/fontSize']),
        );
        expect(operations.revertChange.mock.calls.filter((call) => call[2]?.length)).toHaveLength(1);
    });

    it('показывает автора и значения, запрашивает фильтр сервера и отменяет выбранное изменение', async () => {
        renderPage('changes');

        expect((await screen.findAllByText('Типографика: Размер текста')).length).toBeGreaterThan(0);
        expect(screen.getAllByText(/Анна/).length).toBeGreaterThan(0);
        expect(
            within(screen.getByRole('complementary', { name: 'Подробности изменения' })).getByText('Старое название'),
        ).toBeInTheDocument();
        fireEvent.click(screen.getByRole('button', { name: /^Типографика\s*1$/ }));
        expect(operations.listChanges).toHaveBeenCalledTimes(2);
        fireEvent.click(await screen.findByRole('button', { name: 'Отменить изменение' }));
        await waitFor(() => expect(operations.revertChanges).toHaveBeenCalledWith(context, [change]));
    });

    it('обновляет журнал без автоматического повтора при устаревшей отмене', async () => {
        operations.revertChanges.mockRejectedValueOnce({
            isAxiosError: true,
            response: { data: { code: 'DRAFT_CHANGE_STALE' } },
        });
        renderPage('changes');

        await screen.findAllByText('Типографика: Размер текста');
        fireEvent.click(await screen.findByRole('button', { name: 'Отменить изменение' }));
        expect(await screen.findByRole('alert')).toHaveTextContent('Черновик уже изменился');
        expect(operations.revertChanges).toHaveBeenCalledTimes(1);
        expect(operations.listChanges).toHaveBeenCalledTimes(2);
    });

    it('различает пустой журнал и ошибку загрузки', async () => {
        operations.listChanges.mockResolvedValueOnce([]);
        const first = renderPage('changes');
        expect(await screen.findByText(/Неопубликованных изменений нет/)).toBeInTheDocument();
        first.unmount();

        operations.listChanges.mockRejectedValueOnce(new Error('network'));
        renderPage('changes');
        expect(await screen.findByRole('alert')).toHaveTextContent('Не удалось загрузить журнал');
    });
});

describe('DesignSystemVersionsPage', () => {
    it('использует готовый журнал оболочки для той же границы, не загружая его повторно', async () => {
        render(
            <MemoryRouter initialEntries={['/versions']}>
                <Routes>
                    <Route
                        element={
                            <Outlet
                                context={{
                                    designSystem,
                                    editorContext: context,
                                    updated: {},
                                    reload: operations.reloadEditor,
                                    editorJournal: {
                                        setSource: vi.fn(),
                                        changes: [],
                                        tokens: [],
                                        actorLabels: {},
                                        actions: [],
                                        loading: false,
                                        reload: vi.fn(),
                                    },
                                }}
                            />
                        }
                    >
                        <Route path="versions" element={<DesignSystemVersionsPage />} />
                    </Route>
                </Routes>
            </MemoryRouter>,
        );
        await screen.findByText('Публиковать нечего. Откройте редактор и внесите изменения.');
        expect(operations.listChanges).not.toHaveBeenCalled();
        expect(operations.listJournalTokens).not.toHaveBeenCalled();
    });
    it('разрешает публикацию без примечаний', async () => {
        renderPage('versions');
        await screen.findAllByText('Типографика: Размер текста');
        const publish = screen.getByRole('button', { name: 'Опубликовать версию' });
        expect(publish).toBeEnabled();
        fireEvent.click(publish);
        await waitFor(() =>
            expect(operations.publish).toHaveBeenCalledWith(context, 'draft-1', 7, '0.1.0', '', expect.any(String), 7),
        );
    });

    it('не отправляет форму публикации при нажатии на строку состава без доступного источника', async () => {
        operations.listChanges.mockResolvedValue([{ ...change, entityType: 'unknown' }]);
        renderPage('versions');
        const row = await screen.findByRole('button', { name: /Изменение настройки дизайн-системы/ });
        fireEvent.change(screen.getByLabelText('Описание'), { target: { value: 'Новая версия' } });
        fireEvent.click(row);
        expect(row).toHaveAttribute('type', 'button');
        expect(operations.publish).not.toHaveBeenCalled();
        expect(operations.waitForDraftAutosaveIdle).not.toHaveBeenCalled();
    });

    it('показывает сводку и ведёт в отдельную валидацию без списка проблем', async () => {
        operations.compatibility.mockReturnValue({
            report: {
                context: {},
                blockingCount: 1,
                warningCount: 0,
                items: [{ issueId: 'native', code: 'CORE_PROPERTY_REMOVED', location: { componentName: 'Button' } }],
            },
            reload: vi.fn(),
        });
        renderPage('versions');
        fireEvent.click(await screen.findByRole('button', { name: 'Валидация (1 проблема)' }));
        expect(await screen.findByTestId('problem-destination')).toHaveTextContent('/validation');
        expect(screen.queryByText('Свойство отсутствует в Core')).not.toBeInTheDocument();
        expect(operations.publish).not.toHaveBeenCalled();
    });

    it('блокирует публикацию при конфликте Core и разрешает её при одних предупреждениях', async () => {
        operations.compatibility.mockReturnValue({ report: { blockingCount: 1, warningCount: 0, items: [] } });
        const view = renderPage('versions');
        await waitFor(() => expect(screen.getByLabelText('Номер версии')).toHaveValue('0.1.0'));
        expect(screen.queryByRole('button', { name: 'Опубликовать версию' })).not.toBeInTheDocument();
        expect(screen.getByRole('button', { name: 'Валидация (1 проблема)' })).toHaveClass('release-validation-button');
        view.unmount();
        operations.compatibility.mockReturnValue({ report: { blockingCount: 0, warningCount: 1, items: [] } });
        renderPage('versions');
        await waitFor(() => expect(screen.getByRole('button', { name: 'Опубликовать версию' })).toBeEnabled());
        expect(operations.publish).not.toHaveBeenCalled();
    });

    it.each([0, 2])('блокирует публикацию при ошибке поверх отчёта с %s проблемами', async (blockingCount) => {
        const reload = vi.fn();
        operations.compatibility.mockReturnValue({
            report: { blockingCount },
            error: 'network unavailable',
            reload,
        });
        renderPage('versions');
        await screen.findAllByText('Типографика: Размер текста');
        fireEvent.click(screen.getByRole('button', { name: 'Опубликовать версию' }));
        expect(screen.getByRole('button', { name: 'Опубликовать версию' })).toBeDisabled();
        expect(operations.publish).not.toHaveBeenCalled();
        fireEvent.click(screen.getByRole('button', { name: 'Повторить' }));
        expect(reload).toHaveBeenCalledOnce();
    });

    it.each([
        {
            state: { report: { blockingCount: 0 } },
            label: 'Совместимо',
            hint: 'Блокирующих проблем совместимости нет.',
        },
        {
            state: { report: { blockingCount: 2 } },
            label: 'Есть проблемы',
            hint: 'Публикация недоступна до исправления проблем совместимости.',
        },
        { state: {}, label: 'Проверяем…', hint: 'Проверяем совместимость с выбранными версиями библиотек.' },
        {
            state: { error: 'network unavailable' },
            label: 'Недоступна',
            hint: 'Не удалось проверить совместимость с выбранными версиями библиотек.',
        },
    ])('показывает краткий статус «$label» и полное сообщение только в тултипе', async ({ state, label, hint }) => {
        operations.compatibility.mockReturnValue(state);
        renderPage('versions');
        const status = await screen.findByText(label);
        expect(status).toHaveTextContent(label);
        expect(screen.queryByRole('tooltip')).not.toBeInTheDocument();
        fireEvent.mouseEnter(status);
        expect(await screen.findByRole('tooltip')).toHaveTextContent(hint);
        fireEvent.mouseLeave(status);
        expect(screen.queryByRole('tooltip')).not.toBeInTheDocument();
    });

    it('публикует серверную версию после ожидания автосохранения', async () => {
        renderPage('versions');

        await screen.findAllByText('Типографика: Размер текста');
        fireEvent.change(screen.getByLabelText('Описание'), { target: { value: 'Первая версия' } });
        fireEvent.click(screen.getByRole('button', { name: 'Опубликовать версию' }));

        await waitFor(() => expect(operations.waitForDraftAutosaveIdle).toHaveBeenCalledWith(context, 10_000));
        expect(operations.publish).toHaveBeenCalledWith(
            context,
            'draft-1',
            7,
            '0.1.0',
            'Первая версия',
            expect.any(String),
            7,
        );
        expect(await screen.findByText('Версия 0.1.0 создана')).toBeInTheDocument();
        expect(operations.reloadEditor).toHaveBeenCalledTimes(1);
        expect(screen.queryByText(/npm/i)).not.toBeInTheDocument();
    });

    it('показывает опубликованную версию только для чтения', async () => {
        operations.listVersions.mockResolvedValueOnce([
            {
                id: 'version-1',
                designSystemId: 'ds-1',
                sequenceNumber: 1,
                revision: 7,
                version: '1.0.0',
                changelog: 'Стабильная версия',
                publishedAt: '2026-10-16T11:00:00Z',
            },
        ]);
        renderPage('versions', 'versions?historyVersionId=version-1');

        expect(await screen.findByText('Версия 1.0.0')).toBeInTheDocument();
        expect(screen.getByText('Стабильная версия')).toBeInTheDocument();
        expect(screen.queryByRole('button', { name: 'Опубликовать версию' })).not.toBeInTheDocument();
        expect(screen.queryByText(/Проверки|Контрольная сумма|Восстановить/)).not.toBeInTheDocument();
        expect(screen.getByRole('button', { name: 'Черновик публикации' })).toBeInTheDocument();
        expect(operations.listChanges).toHaveBeenCalledWith(
            { ...context, versionId: 'version-1' },
            expect.any(AbortSignal),
        );
    });

    it('сохраняет параметры формы и требует явного повтора после DRAFT_STALE', async () => {
        operations.publish.mockRejectedValueOnce({
            isAxiosError: true,
            response: { data: { code: 'DRAFT_STALE' } },
        });
        renderPage('versions');
        await screen.findAllByText('Типографика: Размер текста');
        fireEvent.change(screen.getByLabelText('Описание'), { target: { value: 'Новая версия' } });
        fireEvent.click(screen.getByRole('button', { name: 'Опубликовать версию' }));

        expect(await screen.findByText(/Черновик изменился/)).toBeInTheDocument();
        expect(screen.getByLabelText('Описание')).toHaveValue('Новая версия');
        expect(operations.publish).toHaveBeenCalledTimes(1);
        expect(operations.reloadEditor).toHaveBeenCalledTimes(1);
    });

    it('не утверждает, что черновик сохранён, если ожидание автосохранения завершилось ошибкой', async () => {
        operations.waitForDraftAutosaveIdle.mockRejectedValueOnce(new Error('timeout'));
        renderPage('versions');
        await screen.findAllByText('Типографика: Размер текста');
        fireEvent.change(screen.getByLabelText('Описание'), { target: { value: 'Новая версия' } });
        fireEvent.click(screen.getByRole('button', { name: 'Опубликовать версию' }));

        expect(await screen.findByText(/Изменения ещё не сохранены/)).toBeInTheDocument();
        expect(operations.publish).not.toHaveBeenCalled();
    });

    it('не публикует версию при прямом открытии с сохранённым ожидающим изменением компонента', async () => {
        localStorage.setItem('ds_pending_component:project-1:ds-1:tenant-1:Button:request', '{"generation":"g-1"}');
        renderPage('versions');
        await screen.findAllByText('Типографика: Размер текста');
        fireEvent.change(screen.getByLabelText('Описание'), { target: { value: 'Новая версия' } });
        fireEvent.click(screen.getByRole('button', { name: 'Опубликовать версию' }));

        expect(await screen.findByText(/Есть несохранённое изменение компонента/)).toBeInTheDocument();
        expect(operations.publish).not.toHaveBeenCalled();
        localStorage.clear();
    });

    it('предлагает следующий номер после успешной публикации пользовательской версии', async () => {
        operations.publish.mockResolvedValueOnce({
            id: 'version-1',
            designSystemId: 'ds-1',
            sequenceNumber: 1,
            revision: 7,
            version: '1.4.7',
            changelog: 'Версия',
            publishedAt: '2026-10-16T11:00:00Z',
        });
        renderPage('versions');
        await screen.findAllByText('Типографика: Размер текста');
        fireEvent.change(screen.getByLabelText('Номер версии'), { target: { value: '1.4.7' } });
        fireEvent.change(screen.getByLabelText('Описание'), { target: { value: 'Версия' } });
        fireEvent.click(screen.getByRole('button', { name: 'Опубликовать версию' }));

        await screen.findByText('Версия 1.4.7 создана');
        expect(screen.getByLabelText('Номер версии')).toHaveValue('1.4.8');
    });

    it('не принимает запоздавший ответ черновика после выбора опубликованной версии', async () => {
        let resolveDraft: ((value: (typeof change)[]) => void) | undefined;
        const draftResponse = new Promise<(typeof change)[]>((resolve) => {
            resolveDraft = resolve;
        });
        const historicalChange = {
            ...change,
            changeId: 'historical-change',
            entityType: 'tenant',
            entityId: 'tenant-1',
            changedPaths: ['/name'],
            previousValue: { name: 'Старая историческая тема' },
            currentValue: { name: 'Историческая тема' },
        };
        operations.listChanges.mockImplementation((requestedContext: typeof context & { versionId?: string }) =>
            requestedContext.versionId ? Promise.resolve([historicalChange]) : draftResponse,
        );
        operations.listVersions.mockResolvedValue([
            {
                id: 'version-1',
                designSystemId: 'ds-1',
                sequenceNumber: 1,
                revision: 7,
                version: '1.0.0',
                changelog: 'Стабильная версия',
                publishedAt: '2026-10-16T11:00:00Z',
            },
        ]);
        renderPage('versions');

        fireEvent.click(await screen.findByRole('button', { name: /1\.0\.0/ }));
        expect(await screen.findByText('Изменение темы «Историческая тема»')).toBeInTheDocument();
        resolveDraft?.([{ ...change, currentValue: { display_name: 'Запоздавший черновик' } }]);
        await Promise.resolve();

        expect(screen.queryByText('Типографика: Размер текста')).not.toBeInTheDocument();
        expect(screen.getByText('Изменение темы «Историческая тема»')).toBeInTheDocument();
    });

    it('не выдаёт неизвестную версию за активный черновик', async () => {
        renderPage('versions', 'versions?historyVersionId=missing');

        expect(await screen.findByRole('heading', { name: 'Версия не найдена' })).toBeInTheDocument();
        expect(screen.getByRole('alert')).toHaveTextContent('Выбранная версия не существует');
        expect(screen.queryByRole('button', { name: 'Опубликовать версию' })).not.toBeInTheDocument();
    });

    it('не показывает действия записи до подтверждения прав редактора', async () => {
        render(
            <MemoryRouter initialEntries={['/changes']}>
                <Routes>
                    <Route
                        element={
                            <Outlet
                                context={{
                                    designSystem: undefined,
                                    editorContext: context,
                                    updated: {},
                                    reload: operations.reloadEditor,
                                }}
                            />
                        }
                    >
                        <Route path="changes" element={<DesignSystemChangesPage />} />
                    </Route>
                </Routes>
            </MemoryRouter>,
        );

        await screen.findAllByText('Типографика: Размер текста');
        expect(screen.queryByRole('button', { name: 'Отменить изменение' })).not.toBeInTheDocument();
    });

    it('не позволяет старому запросу версий перезаписать список другого контекста', async () => {
        let resolveFirst:
            | ((
                  value: Array<{
                      id: string;
                      designSystemId: string;
                      sequenceNumber: number;
                      revision: number;
                      version: string;
                      changelog: string;
                      publishedAt: string;
                  }>,
              ) => void)
            | undefined;
        const firstResponse = new Promise<
            Array<{
                id: string;
                designSystemId: string;
                sequenceNumber: number;
                revision: number;
                version: string;
                changelog: string;
                publishedAt: string;
            }>
        >((resolve) => {
            resolveFirst = resolve;
        });
        operations.listVersions.mockImplementation((requestedContext: typeof context) =>
            requestedContext.designSystemId === 'ds-1'
                ? firstResponse
                : Promise.resolve([
                      {
                          id: 'version-2',
                          designSystemId: 'ds-2',
                          sequenceNumber: 1,
                          revision: 1,
                          version: '2.0.0',
                          changelog: 'Вторая ДС',
                          publishedAt: '2026-10-16T12:00:00Z',
                      },
                  ]),
        );
        const DynamicParent = () => {
            const [activeContext, setActiveContext] = useState(context);
            return (
                <>
                    <button onClick={() => setActiveContext({ ...context, designSystemId: 'ds-2' })}>Сменить ДС</button>
                    <Outlet
                        context={{
                            designSystem,
                            editorContext: activeContext,
                            updated: {},
                            reload: operations.reloadEditor,
                        }}
                    />
                </>
            );
        };
        render(
            <MemoryRouter initialEntries={['/versions']}>
                <Routes>
                    <Route element={<DynamicParent />}>
                        <Route path="versions" element={<DesignSystemVersionsPage />} />
                    </Route>
                </Routes>
            </MemoryRouter>,
        );

        fireEvent.click(screen.getByRole('button', { name: 'Сменить ДС' }));
        expect(await screen.findByRole('button', { name: /2\.0\.0/ })).toBeInTheDocument();
        resolveFirst?.([
            {
                id: 'version-1',
                designSystemId: 'ds-1',
                sequenceNumber: 1,
                revision: 1,
                version: '1.0.0',
                changelog: 'Первая ДС',
                publishedAt: '2026-10-16T11:00:00Z',
            },
        ]);
        await Promise.resolve();

        expect(screen.queryByRole('button', { name: /1\.0\.0/ })).not.toBeInTheDocument();
        expect(screen.getByRole('button', { name: /2\.0\.0/ })).toBeInTheDocument();
    });
});

it('public versions show the normal version layout without draft, publication or protected reads', async () => {
    rememberDsReadBoundary('/api/projects/project-1/design-systems/ds-1', {
        designSystemId: 'ds-1',
        accessMode: 'public',
        versionId: 'version-1',
        version: '0.1.0',
    });
    operations.listVersions.mockResolvedValue([
        {
            id: 'version-1',
            designSystemId: 'ds-1',
            sequenceNumber: 1,
            revision: 7,
            version: '0.1.0',
            changelog: 'Первая публикация',
            publishedAt: '2026-10-16T11:00:00Z',
        },
        {
            id: 'version-2',
            designSystemId: 'ds-1',
            sequenceNumber: 2,
            revision: 8,
            version: '0.2.0',
            changelog: 'Вторая публикация',
            publishedAt: '2026-10-17T11:00:00Z',
        },
    ]);
    renderPage('versions');
    fireEvent.click(await screen.findByRole('button', { name: /v0.1.0/ }));
    expect(screen.getByRole('button', { name: 'v0.1.0' })).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('main', { name: 'Состав версии' })).toHaveTextContent('v0.1.0');
    expect(screen.getByText('Первая публикация')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Открыть версию' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Черновик публикации' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Опубликовать версию' })).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Номер версии')).not.toBeInTheDocument();
    expect(operations.listChanges).not.toHaveBeenCalled();
    expect(operations.getDesignSystem).not.toHaveBeenCalled();
    expect(operations.compatibility).toHaveBeenCalled();
    expect(operations.compatibility.mock.calls.every(([context]) => context === undefined)).toBe(true);
    expect(operations.publish).not.toHaveBeenCalled();
});

describe('пакетные действия и страницы', () => {
    const groupPage = (): JournalActionPageDto => ({
        snapshot: 'draft-1/7', context: { designSystemId: 'ds-1', draftId: 'draft-1', draftRevision: 7 },
        items: [{
            actionId: 'g_batch', grouped: true, entityType: 'token-value', entityId: 'value-web', path: null,
            sources: ['typography', 'palette'],  actorId: 'user-1', changedAt: change.changedAt,
            operation: 'updated', subject: { token_id: token.id, platform: 'web' },
        }],
        summary: { total: 1, sources: { themes: 0, palette: 1, colors: 0, typography: 1, sizes: 0, components: 0 } },
    });
    const groupDetails = () => ({
        actionId: 'g_batch', snapshot: 'draft-1/7',
        context: { designSystemId: 'ds-1', draftId: 'draft-1', draftRevision: 7 },
        fingerprint: 'batch/2', nextCursor: 'members-next',
        items: [{
            ...change, entityType: 'token-value', entityId: 'value-web', changedPaths: ['/value'],
            previousValue: { token_id: token.id, platform: 'web', value: { fontSize: 16 } },
            currentValue: { token_id: token.id, platform: 'web', value: { fontSize: 18 } },
        }],
    });

    it.each(['list', 'details'])('останавливает обе пагинации при устаревании %s', async (part) => {
        operations.listActions.mockResolvedValue({ ...groupPage(), nextCursor: 'list-next' });
        operations.actionDetails.mockResolvedValue(groupDetails());
        renderPage('changes');
        const row = await screen.findByRole('article');
        fireEvent.click(within(row).getAllByRole('button')[0]);
        await screen.findByRole('button', { name: 'Загрузить ещё изменения группы' });
        const stale = new AxiosError('stale', undefined, undefined, undefined, {
            status: 409, data: { code: 'JOURNAL_SNAPSHOT_STALE' },
        } as AxiosResponse);
        if (part === 'list') operations.listActions.mockRejectedValueOnce(stale);
        else operations.actionDetails.mockRejectedValueOnce(stale);
        fireEvent.click(screen.getByRole('button', {
            name: part === 'list' ? 'Загрузить ещё' : 'Загрузить ещё изменения группы',
        }));
        await waitFor(() => {
            expect(screen.queryByRole('button', { name: 'Загрузить ещё' })).not.toBeInTheDocument();
            expect(screen.queryByRole('button', { name: 'Загрузить ещё изменения группы' })).not.toBeInTheDocument();
        });
        expect(row).toBeVisible();
        expect(screen.getByLabelText('Подробности изменения')).toHaveTextContent('18');
    });

    const selectionPage = (): JournalActionPageDto => {
        const page = groupPage();
        page.items.push({
            actionId: 's_token_token-1_', grouped: false, entityType: 'token', entityId: token.id, path: null,
            sources: ['typography'], actorId: 'user-1', changedAt: change.changedAt, operation: 'updated',
            subject: { display_name: 'Новое название' },
        });
        page.summary = { total: 2, sources: { ...page.summary!.sources, typography: 2 } };
        return page;
    };

    it('отменяет отмеченные строки вместе со связанными изменениями из расчёта', async () => {
        const page = selectionPage();
        operations.listActions.mockResolvedValue(page);
        operations.actionDetails.mockResolvedValue(groupDetails());
        // Автор вне проекта и изменение без автора подписаны так же, как в подробностях.
        const departed = { ...page.items[1], actionId: 's_token_departed_', entityId: 'departed', actorId: 'gone' };
        const migrated = { ...page.items[1], actionId: 's_token_migrated_', entityId: 'migrated', actorId: null };
        operations.planSelectionRevert.mockResolvedValue({
            draftRevision: 7, fingerprint: 'print', selectedCount: 1, related: [page.items[0], departed, migrated],
            affectedSources: ['typography', 'palette'], blockedReason: null,
        });
        operations.revertSelection.mockResolvedValue({});
        renderPage('changes');
        const boxes = await screen.findAllByRole('checkbox', { name: /^Выбрать: / });
        expect(boxes).toHaveLength(2);
        expect(screen.queryByRole('button', { name: 'Отменить выбранные' })).not.toBeInTheDocument();
        fireEvent.click(boxes[1]);
        expect(screen.getByText('Выбрано: 1 изменение')).toBeInTheDocument();
        expect(screen.getByRole('checkbox', { name: 'Выбрать всё' })).toBePartiallyChecked();
        expect(screen.getByRole('button', { name: 'Отменить весь черновик' })).toBeInTheDocument();
        // Одна отмеченная строка: кнопка подробностей сохраняет подпись строки, но отменяет через расчёт.
        expect(screen.queryByRole('button', { name: 'Отменить группу' })).not.toBeInTheDocument();
        fireEvent.click(screen.getByRole('button', { name: 'Отменить изменение' }));
        const dialog = await screen.findByRole('dialog');
        const related = await within(dialog).findByRole('list', { name: 'Связанные изменения' });
        const rows = within(related).getAllByRole('listitem');
        expect(rows).toHaveLength(3);
        expect(dialog).toHaveTextContent('Будет отменено вместе с выбранным');
        expect(rows[0]).toHaveTextContent('Анна');
        expect(rows[1]).toHaveTextContent('Участник проекта');
        expect(rows[1]).not.toHaveTextContent('gone');
        expect(rows[2]).toHaveTextContent('Системное изменение');
        expect(operations.planSelectionRevert).toHaveBeenCalledExactlyOnceWith(
            context, 'draft-1', 7, { mode: 'ids', actionIds: ['s_token_token-1_'] },
        );
        expect(operations.revertSelection).not.toHaveBeenCalled();
        fireEvent.click(within(dialog).getByRole('button', { name: 'Отменить изменения' }));
        await waitFor(() => expect(operations.revertSelection).toHaveBeenCalledExactlyOnceWith(
            context, 'draft-1', 7, { mode: 'ids', actionIds: ['s_token_token-1_'] }, 'print',
        ));
    });

    it('устаревший снимок снимает выбор и блокирует флажки до обновления журнала', async () => {
        operations.listActions.mockResolvedValue({ ...selectionPage(), nextCursor: 'list-next' });
        operations.actionDetails.mockResolvedValue(groupDetails());
        renderPage('changes');
        const boxes = await screen.findAllByRole('checkbox', { name: /^Выбрать: / });
        fireEvent.click(boxes[1]);
        expect(screen.getByText('Выбрано: 1 изменение')).toBeInTheDocument();
        operations.listActions.mockRejectedValueOnce(new AxiosError('stale', undefined, undefined, undefined, {
            status: 409, data: { code: 'JOURNAL_SNAPSHOT_STALE' },
        } as AxiosResponse));
        fireEvent.click(screen.getByRole('button', { name: 'Загрузить ещё' }));
        await waitFor(() => expect(screen.queryByText(/^Выбрано:/)).not.toBeInTheDocument());
        for (const box of screen.getAllByRole('checkbox')) {
            expect(box).not.toBeChecked();
            expect(box).toBeDisabled();
        }
        expect(operations.planSelectionRevert).not.toHaveBeenCalled();
    });

    it('«Выбрать всё» передаёт фильтр целиком и блокирует неотменяемый выбор', async () => {
        operations.listActions.mockResolvedValue(selectionPage());
        operations.actionDetails.mockResolvedValue(groupDetails());
        operations.planSelectionRevert.mockResolvedValue({
            draftRevision: 7, fingerprint: 'print', selectedCount: 2, related: [], affectedSources: ['typography'],
            blockedReason: 'REVERT_DEPENDENCY_CONFLICT',
        });
        renderPage('changes');
        const all = await screen.findByRole('checkbox', { name: 'Выбрать всё' });
        await waitFor(() => expect(all).toBeEnabled());
        fireEvent.click(all);
        expect(screen.getByText('Выбрано: 2 изменения')).toBeInTheDocument();
        expect(screen.getAllByRole('button', { name: 'Отменить выбранные' })).toHaveLength(1);
        fireEvent.click(screen.getByRole('button', { name: 'Отменить выбранные' }));
        const dialog = await screen.findByRole('dialog');
        await within(dialog).findByText(/нельзя отменить из-за зависимых данных/);
        expect(within(dialog).getByRole('button', { name: 'Отменить изменения' })).toBeDisabled();
        expect(operations.planSelectionRevert).toHaveBeenCalledWith(
            context, 'draft-1', 7, { mode: 'filter', source: null, excludedActionIds: [] },
        );
        expect(operations.revertSelection).not.toHaveBeenCalled();
    });

    it('предупреждает о другом разделе общего пакета до единой отмены выбранного источника', async () => {
        const page = groupPage();
        page.summary!.affectedSources = ['typography', 'palette'];
        page.summary!.sources.palette = 41;
        operations.listActions.mockResolvedValue(page);
        operations.actionDetails.mockResolvedValue(groupDetails());
        operations.revertDraft.mockResolvedValue({});
        renderPage('changes');
        fireEvent.click(await screen.findByRole('button', { name: /^Палитра\s*41$/ }));
        const reset = await screen.findByRole('button', { name: 'Отменить изменения раздела' });
        await waitFor(() => expect(reset).toBeEnabled());
        fireEvent.click(reset);
        const dialog = await screen.findByRole('dialog');
        expect(dialog).toHaveTextContent('41 изменение');
        expect(dialog).toHaveTextContent('Типографика');
        expect(dialog).toHaveTextContent('Пакеты отменяются целиком');
        expect(operations.revertDraft).not.toHaveBeenCalled();
        fireEvent.click(within(dialog).getByRole('button', { name: 'Отменить изменения' }));
        await waitFor(() => expect(operations.revertDraft).toHaveBeenCalledExactlyOnceWith(context, 'draft-1', 7, 'palette'));
        expect(operations.revertAction).not.toHaveBeenCalled();
    });

    it('после отмены перечитывает текущий фильтр, даже если его сменили во время запроса', async () => {
        const page = groupPage();
        page.summary!.affectedSources = ['typography', 'palette'];
        operations.listActions.mockResolvedValue(page);
        operations.actionDetails.mockResolvedValue(groupDetails());
        let finish!: () => void;
        operations.revertDraft.mockImplementation(() => new Promise<void>((resolve) => { finish = resolve; }));
        renderPage('changes');
        fireEvent.click(await screen.findByRole('button', { name: /^Палитра\s*1$/ }));
        const reset = await screen.findByRole('button', { name: 'Отменить изменения раздела' });
        await waitFor(() => expect(reset).toBeEnabled());
        fireEvent.click(reset);
        fireEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Отменить изменения' }));
        await waitFor(() => expect(operations.revertDraft).toHaveBeenCalledTimes(1));
        fireEvent.click(screen.getByRole('button', { name: /^Типографика\s*1$/ }));
        await waitFor(() => expect(operations.listActions).toHaveBeenLastCalledWith(
            context, expect.objectContaining({ source: 'typography' }),
        ));
        const calls = operations.listActions.mock.calls.length;
        await act(async () => { finish(); });
        await waitFor(() => expect(operations.listActions.mock.calls.length).toBeGreaterThan(calls));
        expect(operations.listActions).toHaveBeenLastCalledWith(context, expect.objectContaining({ source: 'typography' }));
    });

    it('считает пакет один раз и отправляет одну отмену после подтверждения при частичных подробностях', async () => {
        operations.listActions.mockResolvedValue(groupPage());
        operations.actionDetails.mockResolvedValue(groupDetails());
        operations.revertAction.mockResolvedValue({});
        renderPage('changes');
        const cancel = await screen.findByRole('button', { name: /^Отменить группу:/ });
        expect(screen.getByRole('button', { name: /^Все изменения\s*1$/ })).toBeVisible();
        expect(screen.getByRole('button', { name: /^Палитра\s*1$/ })).toBeVisible();
        expect(screen.getByRole('button', { name: /^Типографика\s*1$/ })).toBeVisible();
        fireEvent.click(cancel);
        const dialog = await screen.findByRole('dialog');
        expect(dialog).toHaveTextContent('незагруженные строки');
        expect(operations.revertAction).not.toHaveBeenCalled();
        operations.listActions.mockResolvedValue({ ...groupPage(), items: [], summary: { ...groupPage().summary!, total: 0 } });
        fireEvent.click(within(dialog).getByRole('button', { name: 'Отменить изменения' }));
        await waitFor(() => expect(operations.revertAction).toHaveBeenCalledWith(context, 'g_batch', 'draft-1', 'batch/2'));
        expect(operations.revertAction).toHaveBeenCalledOnce();
        expect(operations.revertChanges).not.toHaveBeenCalled();
        expect(operations.revertChange).not.toHaveBeenCalled();
    });

    it('дозагружает состав и отменяет одно серверное действие с тем же отпечатком', async () => {
        operations.listActions.mockResolvedValue(groupPage());
        const first = groupDetails();
        operations.actionDetails.mockResolvedValueOnce(first).mockResolvedValueOnce({
            ...first, nextCursor: null,
            items: [{ ...first.items[0], entityId: 'value-ios',
                previousValue: { token_id: token.id, platform: 'ios', value: { fontSize: 16 } },
                currentValue: { token_id: token.id, platform: 'ios', value: { fontSize: 20 } },
            }],
        });
        renderPage('changes');
        const row = await screen.findByRole('article');
        fireEvent.click(within(row).getAllByRole('button')[0]);
        fireEvent.click(await screen.findByRole('button', { name: 'Загрузить ещё изменения группы' }));
        await waitFor(() => expect(operations.actionDetails).toHaveBeenLastCalledWith(
            context, 'g_batch', 'draft-1/7', expect.objectContaining({ cursor: 'members-next' }),
        ));
        await waitFor(() => expect(screen.queryByRole('button', { name: 'Загрузить ещё изменения группы' })).not.toBeInTheDocument());
        const details = screen.getByRole('complementary', { name: 'Подробности изменения' });
        fireEvent.click(within(details).getByRole('button', { name: 'Отменить группу', exact: true }));
        const dialog = await screen.findByRole('dialog');
        fireEvent.click(within(dialog).getByRole('button', { name: 'Отменить изменения' }));
        await waitFor(() => expect(operations.revertAction).toHaveBeenCalledExactlyOnceWith(context, 'g_batch', 'draft-1', 'batch/2'));
        expect(operations.revertChanges).not.toHaveBeenCalled();
    });

    it('сбрасывает весь черновик с подтверждённой редакцией и перечитывает редактор целиком', async () => {
        operations.listActions.mockResolvedValue({ ...groupPage(), summary: { ...groupPage().summary!, total: 17 } });
        operations.actionDetails.mockResolvedValue(groupDetails());
        operations.revertDraft.mockResolvedValue({});
        renderPage('changes');
        fireEvent.click(await screen.findByRole('button', { name: 'Отменить весь черновик' }));
        const dialog = await screen.findByRole('dialog');
        expect(dialog).toHaveTextContent('всех участников во всех темах');
        expect(operations.revertDraft).not.toHaveBeenCalled();
        fireEvent.click(within(dialog).getByRole('button', { name: 'Отменить изменения' }));
        await waitFor(() => expect(operations.revertDraft).toHaveBeenCalledWith(context, 'draft-1', 7, undefined));
        await waitFor(() => expect(operations.refreshChanges).toHaveBeenCalledWith([], { outcome: 'unknown' }));
    });

    it('запрашивает выбранный источник на сервере и сохраняет общий счётчик группы', async () => {
        operations.listActions.mockResolvedValue(groupPage());
        operations.actionDetails.mockResolvedValue(groupDetails());
        renderPage('changes');
        fireEvent.click(await screen.findByRole('button', { name: /^Палитра\s*1$/ }));
        await waitFor(() => expect(operations.listActions).toHaveBeenLastCalledWith(
            context, expect.objectContaining({ source: 'palette' }),
        ));
        expect(await screen.findByRole('button', { name: /^Все изменения\s*1$/ })).toBeVisible();
    });
});

it.each([
    { type: 'shape', name: 'round.xxxs', title: 'Радиус: XXXS' },
    { type: 'fontFamily', name: 'font.family.test', title: 'Семейство шрифтов: XXXS' },
])('shows a newly created $type without technical definition diffs', async ({ type, name, title }) => {
    operations.listJournalTokens.mockResolvedValue([{ ...token, name, type, displayName: 'XXXS' }]);
    operations.listChanges.mockResolvedValue([{
        ...change, operation: 'created', previousValue: null,
        changedPaths: ['/name', '/type', '/group_id', '/display_name', '/position'],
        currentValue: { name, type, display_name: 'XXXS', group_id: null, position: 0 },
    }]);
    renderPage('changes');
    fireEvent.click(await screen.findByRole('button', { name: new RegExp(`^${title}`) }));
    const inspector = screen.getByRole('complementary', { name: 'Подробности изменения' });
    await waitFor(() => expect(inspector).toHaveTextContent('Код токена'));
    expect(inspector).toHaveTextContent(name);
    expect(inspector).toHaveTextContent('Создание токена');
    expect(inspector).not.toHaveTextContent('Группа');
    expect(inspector).not.toHaveTextContent('Позиция');
    expect(inspector).not.toHaveTextContent('Не задано');
});

it('показывает созданный радиус во вкладках платформ предметным значением без native-дискриминатора', async () => {
    const radius = { ...token, name: 'round.xxxs', type: 'shape', displayName: 'XXXS' };
    operations.listJournalTokens.mockResolvedValue([radius]);
    operations.listActions.mockResolvedValue({
        snapshot: 'draft-1/7', context: { draftId: 'draft-1', draftRevision: 7 },
        items: [{
            actionId: 'g_radius', grouped: true, entityType: 'token', entityId: token.id,
            path: null, sources: ['sizes'], operation: 'created', changedAt: change.changedAt,
            subject: { name: radius.name, type: radius.type, display_name: radius.displayName },
        }],
        summary: { total: 1, sources: { sizes: 1 } },
    });
    operations.actionDetails.mockResolvedValue({
        actionId: 'g_radius', snapshot: 'draft-1/7', context: {}, fingerprint: 'radius/1',
        items: [{
            ...change, operation: 'created', previousValue: null, changedPaths: ['/name', '/type', '/display_name'],
            currentValue: { name: radius.name, type: radius.type, display_name: radius.displayName },
        }, ...['web', 'ios', 'android'].map((platform) => ({
            ...change, changeId: `radius-${platform}`, entityType: 'token-value', entityId: `radius-${platform}`,
            operation: 'created', previousValue: null, changedPaths: ['/value'],
            currentValue: { token_id: token.id, platform, value: platform === 'web' ? ['0.125rem'] : [{ kind: 'round', cornerRadius: 2 }] },
        }))],
    });
    renderPage('changes');
    const inspector = screen.getByRole('complementary', { name: 'Подробности изменения' });
    for (const platform of ['Web', 'iOS', 'Android']) {
        fireEvent.click(await within(inspector).findByRole('tab', { name: platform }));
        expect(within(inspector).getByText('Радиус: XXXS · Радиус, px')).toBeVisible();
        expect(within(inspector).getByText('2', { exact: true })).toBeVisible();
        expect(within(inspector).queryByText('round', { exact: true })).toBeNull();
        expect(inspector).not.toHaveTextContent('Параметр');
    }
});
