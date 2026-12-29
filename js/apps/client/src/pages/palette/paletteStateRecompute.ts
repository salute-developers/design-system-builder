import { waitForDraftAutosaveIdle } from '../../api/draftAutosaveActivity';
import { httpFailure } from '../../api/editorHttp';
import { tokenRepository } from '../../api/tokenRepository';
import type { PaletteContext, ThemePalette } from '../../modules/palette';
import { paletteRepository, paletteSessionTokens } from '../../palette/paletteSession';
import {
    recomputeRampStates,
    type RampStatesDeps,
    type RampStatesResult,
    type RampStatesScope,
} from '../../palette/recomputeRampStates';
import { stateBaseFromValues, stateItems } from '../colors/colorTokenEditor';

const AUTOSAVE_TIMEOUT_MS = 30_000;

/**
 * Пересчёт состояний после операции палитры (режим `api`): ждёт простоя автосохранения черновика, читает значения
 * темы, считает тем же путём, что редактор цветов, и сохраняет пакетом. На конфликт ревизии — одна повторная попытка
 * с ревизией из ответа: значения перечитываются и считаются заново.
 */
export const recomputePaletteStates = async (
    context: PaletteContext,
    scope: RampStatesScope,
    before: ThemePalette,
    editRevision: number,
): Promise<RampStatesResult> => {
    await waitForDraftAutosaveIdle(context, AUTOSAVE_TIMEOUT_MS);
    const session = paletteSessionTokens(context);
    if (!session) throw new Error('Тема палитры не открыта в редакторе');
    const { tokens, drafted } = session;
    const deps: RampStatesDeps = {
        links: (ctx, query) => paletteRepository.links(ctx, query),
        tokens: () => tokens,
        drafted: (tokenId) => drafted.has(tokenId),
        readValues: (tokenIds) => tokenRepository.loadTenantValues(context, tokenIds),
        stateValues: (member, state, values, tokenId) =>
            stateItems(member, state, (mode) => stateBaseFromValues(values, tokenId, 'color', mode), 'keep'),
        save: (values, revision) => tokenRepository.saveTenantValues(context, revision, values),
    };
    try {
        return await recomputeRampStates(context, scope, before, editRevision, deps);
    } catch (error) {
        const failure = httpFailure(error);
        if (failure?.status !== 409 || failure.code !== 'TENANT_EDIT_CONFLICT') throw error;
        const revision = failure.editRevision ?? (await paletteRepository.load(context)).editRevision;
        return recomputeRampStates(context, scope, before, revision, deps);
    }
};
