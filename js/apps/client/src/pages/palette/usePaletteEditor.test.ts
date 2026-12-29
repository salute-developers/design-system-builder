import { act, renderHook } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const repository = vi.hoisted(() => ({ source: 'local' as 'local' | 'api', load: vi.fn() }));
vi.mock('../../palette/paletteSession', () => ({ paletteRepository: repository }));
const recompute = vi.hoisted(() => vi.fn());
vi.mock('./paletteStateRecompute', () => ({ recomputePaletteStates: recompute }));

import type { DesignSystem } from '../../controllers';
import { PaletteOperationError, type ThemePalette } from '../../modules/palette';
import { paletteRevision, usePaletteEditor } from './usePaletteEditor';
import { setDraftAutosaveActivity } from '../../api/draftAutosaveActivity';

const palette = { tenantId: 't', editRevision: 3 } as ThemePalette;
const designSystem = (editRevision?: number) => {
    const parameters = { editRevision };
    return { getParameters: () => parameters } as unknown as DesignSystem;
};
const context = { projectId: 'p', designSystemId: 'd', tenantId: 't' };

const renderEditor = (ds: DesignSystem) => {
    const props = {
        context,
        palette,
        designSystem: ds,
        setPalette: vi.fn(),
        rerender: vi.fn(),
        refreshTokens: vi.fn(async () => undefined),
    };
    const hook = renderHook(() => usePaletteEditor(props));
    return { ...hook, props };
};

const conflict = () => new PaletteOperationError(409, 'TENANT_EDIT_CONFLICT', 'Conflict');

beforeEach(() => {
    vi.clearAllMocks();
    repository.load.mockResolvedValue(palette);
});

describe('paletteRevision', () => {
    it('в режиме local берёт ревизию палитры', () => {
        repository.source = 'local';
        expect(paletteRevision(palette, designSystem(7))).toBe(3);
    });

    it('в режиме api берёт общую ревизию темы, а без неё — ревизию палитры', () => {
        repository.source = 'api';
        expect(paletteRevision(palette, designSystem(7))).toBe(7);
        expect(paletteRevision(palette, designSystem())).toBe(3);
        expect(paletteRevision(palette, null)).toBe(3);
    });
});

describe('usePaletteEditor.run', () => {
    it('returns a committed detach immediately and defers token reload until recovery', async () => {
        repository.source = 'api';
        const { result, props } = renderEditor(designSystem(7));
        setDraftAutosaveActivity(context, 'tokens', 'error');
        try {
            let value: unknown;
            await act(async () => {
                value = await result.current.run(
                    async () => ({ editRevision: 8, value: 'removed' }),
                    () => ({ title: 'Удалено' }),
                    { tokensChanged: true },
                );
            });
            expect(value).toBe('removed');
            expect(props.setPalette).toHaveBeenCalledWith(palette);
            expect(props.refreshTokens).not.toHaveBeenCalled();
            expect(result.current.toast).toMatchObject({ tone: 'success' });
            await act(async () => setDraftAutosaveActivity(context, 'tokens', 'saved'));
            expect(props.refreshTokens).toHaveBeenCalledOnce();
        } finally {
            setDraftAutosaveActivity(context, 'tokens', null);
        }
    });
    it('refreshes a successful palette mutation despite an unrelated failed token queue', async () => {
        repository.source = 'api';
        const { result, props } = renderEditor(designSystem(7));
        setDraftAutosaveActivity(context, 'tokens', 'error');
        try {
            await act(() =>
                result.current.run(
                    async () => ({ editRevision: 8, value: 'saved' }),
                    () => ({ title: 'Готово' }),
                ),
            );
            expect(props.setPalette).toHaveBeenCalledWith(palette);
            expect(result.current.toast).toMatchObject({ tone: 'success' });
        } finally {
            setDraftAutosaveActivity(context, 'tokens', null);
        }
    });
    it('api: операция идёт с ревизией темы, новая ревизия записывается в параметры темы', async () => {
        repository.source = 'api';
        const ds = designSystem(7);
        const { result, props } = renderEditor(ds);
        const operation = vi.fn(async (editRevision: number) => ({ editRevision: editRevision + 1, value: 'ok' }));
        await act(() => result.current.run(operation, () => ({ title: 'Готово' })));
        expect(operation).toHaveBeenCalledWith(7);
        expect(ds.getParameters()?.editRevision).toBe(8);
        expect(props.rerender).toHaveBeenCalled();
        expect(result.current.toast).toMatchObject({ tone: 'success', title: 'Готово' });
    });

    it('api: конфликт обновляет данные без размонтирования и сохраняет состояние экрана', async () => {
        repository.source = 'api';
        const { result, props } = renderEditor(designSystem(7));
        act(() => result.current.setSearch('accent'));
        await act(() =>
            result.current.run(
                () => Promise.reject(conflict()),
                () => ({ title: 'Готово' }),
            ),
        );
        expect(props.refreshTokens).toHaveBeenCalledTimes(1);
        expect(repository.load).not.toHaveBeenCalled();
        expect(result.current.search).toBe('accent');
        expect(result.current.toast).toMatchObject({ tone: 'error', title: 'Тема изменена в другом месте' });
    });

    it('local: конфликт перечитывает только палитру', async () => {
        repository.source = 'local';
        const { result, props } = renderEditor(designSystem());
        await act(() =>
            result.current.run(
                () => Promise.reject(conflict()),
                () => ({ title: 'Готово' }),
            ),
        );
        expect(props.refreshTokens).not.toHaveBeenCalled();
        expect(props.setPalette).toHaveBeenCalledWith(palette);
        expect(result.current.toast).toMatchObject({ tone: 'error' });
    });

    it('другая ошибка не меняет палитру и показывает текст ошибки', async () => {
        repository.source = 'local';
        const { result, props } = renderEditor(designSystem());
        await act(() =>
            result.current.run(
                () => Promise.reject(new Error('Сбой')),
                () => ({ title: 'Готово' }),
            ),
        );
        expect(props.setPalette).not.toHaveBeenCalled();
        expect(result.current.toast).toMatchObject({
            tone: 'error',
            title: 'Не удалось изменить палитру',
            text: 'Сбой',
        });
    });

    it('api: замена ссылок обновляет токены без сброса выбора и поиска палитры', async () => {
        repository.source = 'api';
        const { result, props } = renderEditor(designSystem(7));
        act(() => result.current.setSearch('green'));
        await act(() =>
            result.current.run(
                async () => ({ editRevision: 0, value: 'ok' }),
                () => ({ title: 'Растяжка удалена' }),
                { tokensChanged: true },
            ),
        );
        expect(props.refreshTokens).toHaveBeenCalledOnce();
        expect(result.current.search).toBe('green');
        expect(result.current.toast).toMatchObject({ tone: 'success', title: 'Растяжка удалена' });
    });

    describe('пересчёт состояний', () => {
        const scope = { groupId: 'accent', slot: { type: 'general' as const, shade: 'malachite' } };
        const replace = (editor: ReturnType<typeof renderEditor>['result']) =>
            act(() =>
                editor.current.run(
                    async (editRevision: number) => ({ editRevision: editRevision + 1, value: 'ok' }),
                    () => ({ title: 'Палитра заменена', text: 'Связи сохранены.' }),
                    { recompute: scope },
                ),
            );

        it('api: пересчитывает с ревизией операции, записывает ревизию ответа и обновляет токены', async () => {
            repository.source = 'api';
            recompute.mockResolvedValue({ saved: 12, editRevision: 9 });
            const ds = designSystem(7);
            const { result, props } = renderEditor(ds);
            await replace(result);
            expect(recompute).toHaveBeenCalledWith(context, scope, palette, 8);
            expect(ds.getParameters()?.editRevision).toBe(9);
            expect(props.refreshTokens).toHaveBeenCalledOnce();
            expect(result.current.toast).toMatchObject({
                tone: 'success',
                text: 'Связи сохранены. Пересчитано состояний: 12.',
            });
        });

        it('следующая операция идёт с ревизией после пересчёта', async () => {
            repository.source = 'api';
            recompute.mockResolvedValue({ saved: 2, editRevision: 9 });
            const ds = designSystem(7);
            const { result, rerender } = renderEditor(ds);
            await replace(result);
            rerender();
            const next = vi.fn(async (editRevision: number) => ({ editRevision: editRevision + 1, value: 'ok' }));
            await act(() => result.current.run(next, () => ({ title: 'Готово' })));
            expect(next).toHaveBeenCalledWith(9);
        });

        it('без изменённых значений уведомление не дополняется, токены не обновляются', async () => {
            repository.source = 'api';
            recompute.mockResolvedValue({ saved: 0, editRevision: null });
            const ds = designSystem(7);
            const { result, props } = renderEditor(ds);
            await replace(result);
            expect(ds.getParameters()?.editRevision).toBe(8);
            expect(props.refreshTokens).not.toHaveBeenCalled();
            expect(result.current.toast).toMatchObject({ tone: 'success', text: 'Связи сохранены.' });
        });

        it('ошибка сохранения показывает уведомление с повтором, повтор пересчитывает заново', async () => {
            repository.source = 'api';
            vi.spyOn(console, 'error').mockImplementation(() => undefined);
            recompute.mockRejectedValueOnce(new Error('Сбой')).mockResolvedValueOnce({ saved: 3, editRevision: 10 });
            const ds = designSystem(7);
            const { result, props } = renderEditor(ds);
            await replace(result);
            expect(ds.getParameters()?.editRevision).toBe(8);
            expect(result.current.toast).toMatchObject({
                tone: 'error',
                title: 'Палитра изменена, но производные состояния не пересчитаны',
                action: { label: 'Повторить' },
            });
            await act(async () => {
                result.current.toast?.action?.run();
                await vi.waitFor(() => expect(recompute).toHaveBeenCalledTimes(2));
            });
            await vi.waitFor(() =>
                expect(result.current.toast).toMatchObject({ tone: 'success', text: 'Пересчитано состояний: 3.' }),
            );
            expect(recompute).toHaveBeenLastCalledWith(context, scope, palette, 8);
            expect(ds.getParameters()?.editRevision).toBe(10);
            expect(props.refreshTokens).toHaveBeenCalledOnce();
        });

        it('local: пересчёт не вызывается', async () => {
            repository.source = 'local';
            const { result } = renderEditor(designSystem());
            await replace(result);
            expect(recompute).not.toHaveBeenCalled();
            expect(result.current.toast).toMatchObject({ tone: 'success', text: 'Связи сохранены.' });
        });
    });
});
