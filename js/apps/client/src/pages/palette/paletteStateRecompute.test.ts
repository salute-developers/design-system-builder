import { AxiosError, type AxiosResponse } from 'axios';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const mocks = vi.hoisted(() => ({
    wait: vi.fn(async () => undefined),
    recompute: vi.fn(),
    load: vi.fn(),
}));
vi.mock('../../api/draftAutosaveActivity', () => ({ waitForDraftAutosaveIdle: mocks.wait }));
vi.mock('../../palette/recomputeRampStates', () => ({ recomputeRampStates: mocks.recompute }));
vi.mock('../../palette/paletteSession', () => ({
    paletteSessionTokens: () => ({ tokens: [], drafted: new Set<string>() }),
    paletteRepository: { source: 'api', load: mocks.load, links: vi.fn() },
}));

import type { ThemePalette } from '../../modules/palette';
import { recomputePaletteStates } from './paletteStateRecompute';

const context = { projectId: 'p', designSystemId: 'd', tenantId: 't' };
const scope = { groupId: 'accent', slot: { type: 'general' as const, shade: 'malachite' } };
const before = { editRevision: 3 } as ThemePalette;

const conflict = (editRevision?: number) =>
    new AxiosError('Conflict', '409', undefined, undefined, {
        status: 409,
        data: { code: 'TENANT_EDIT_CONFLICT', ...(editRevision === undefined ? {} : { editRevision }) },
    } as AxiosResponse);

beforeEach(() => vi.clearAllMocks());

describe('recomputePaletteStates', () => {
    it('ждёт простоя автосохранения до чтения значений', async () => {
        const order: string[] = [];
        mocks.wait.mockImplementationOnce(async () => void order.push('wait'));
        mocks.recompute.mockImplementationOnce(async () => {
            order.push('recompute');
            return { saved: 1, editRevision: 9 };
        });
        await expect(recomputePaletteStates(context, scope, before, 8)).resolves.toEqual({ saved: 1, editRevision: 9 });
        expect(order).toEqual(['wait', 'recompute']);
    });

    it('конфликт ревизии: одна повторная попытка с ревизией из ответа', async () => {
        mocks.recompute.mockRejectedValueOnce(conflict(11)).mockResolvedValueOnce({ saved: 2, editRevision: 12 });
        await expect(recomputePaletteStates(context, scope, before, 8)).resolves.toEqual({
            saved: 2,
            editRevision: 12,
        });
        expect(mocks.recompute).toHaveBeenCalledTimes(2);
        expect(mocks.recompute.mock.calls[1][3]).toBe(11);
    });

    it('конфликт без ревизии в ответе берёт ревизию перечитанной палитры', async () => {
        mocks.load.mockResolvedValueOnce({ editRevision: 14 });
        mocks.recompute.mockRejectedValueOnce(conflict()).mockResolvedValueOnce({ saved: 1, editRevision: 15 });
        await recomputePaletteStates(context, scope, before, 8);
        expect(mocks.recompute.mock.calls[1][3]).toBe(14);
    });

    it('второй конфликт и другие ошибки пробрасываются', async () => {
        mocks.recompute.mockRejectedValueOnce(conflict(11)).mockRejectedValueOnce(conflict(12));
        await expect(recomputePaletteStates(context, scope, before, 8)).rejects.toBeInstanceOf(AxiosError);
        expect(mocks.recompute).toHaveBeenCalledTimes(2);
        mocks.recompute.mockRejectedValueOnce(new Error('Сбой'));
        await expect(recomputePaletteStates(context, scope, before, 8)).rejects.toThrow('Сбой');
    });
});
