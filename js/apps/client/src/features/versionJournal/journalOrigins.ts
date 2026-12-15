import type { TokenDefinitionDto } from '../../api/editorContracts';
import type { JournalMutationOriginDto } from '../../api/journalActionContracts';
import type { JournalChangedField } from './journalFields';
import { STATE_LABELS, contextOfSubgroup, memberName, parseMemberName } from '../../modules/colorTokens/domain/family';

export const journalPlatformLabels: Record<string, string> = { web: 'Web', ios: 'iOS', android: 'Android' };
const modeLabels: Record<string, string> = { light: 'Светлый режим', dark: 'Тёмный режим' };
const contextLabels: Record<string, string> = { ondark: 'OnDark', onlight: 'OnLight', inverse: 'Inverse' };
const unique = (values: string[]) => [...new Set(values)];

/** Подпись строится из записанного источника команды, независимо от оставшегося состава пакета. */
export const journalOriginSummary = (origins: JournalMutationOriginDto[], tokens: TokenDefinitionDto[]) => {
    const byId = new Map(tokens.map((token) => [token.id, token]));
    const byName = new Map(tokens.map((token) => [token.name, token]));
    const known = origins.flatMap((origin) => {
        const token = byId.get(origin.tokenId);
        if (!token) return [];
        const family = parseMemberName(token.name);
        const primary = family ? (byName.get(memberName(family, 'default')) ?? token) : token;
        const context = family && contextOfSubgroup(family.subgroup);
        const variant = [context ? contextLabels[context] : '', family?.state ? STATE_LABELS[family.state] : '']
            .filter(Boolean)
            .join(' · ');
        return [{ origin, token, primary, variant }];
    });
    if (!known.length) return undefined;
    const names = unique(known.map(({ primary }) => primary.displayName ?? primary.name));
    const types = unique(known.map(({ token }) => token.type));
    const prefix = types.length === 1 ? (types[0] === 'gradient' ? 'Градиент' : 'Цвет') : 'Цветовые токены';
    const modes = ['light', 'dark'].filter((mode) => known.some(({ origin }) => origin.mode === mode));
    const variants = unique(known.map(({ variant }) => variant).filter(Boolean));
    return {
        title: [`${prefix}: ${names.join(', ')}`, ...variants, modes.map((mode) => modeLabels[mode]).join(' + ')].join(
            ' · ',
        ),
        platforms: ['web', 'ios', 'android']
            .filter((platform) => known.some(({ origin }) => origin.platform === platform))
            .map((platform) => journalPlatformLabels[platform])
            .join(' / '),
        descriptions: unique(
            known.map(({ origin, token }) =>
                [token.displayName ?? token.name, modeLabels[origin.mode], journalPlatformLabels[origin.platform]].join(
                    ' · ',
                ),
            ),
        ),
    };
};

/** Классификация относится к предметному адресу, а не к тексту подписи поля. */
export const journalFieldOrigin = (
    field: JournalChangedField,
    origins: JournalMutationOriginDto[],
    tokens: TokenDefinitionDto[],
): Pick<JournalChangedField, 'role'> => {
    if (!field.tokenId) return { role: 'other' };
    const sameTheme = origins.filter((origin) => !field.tenantId || origin.tenantId === field.tenantId);
    if (
        sameTheme.some(
            (origin) =>
                origin.tokenId === field.tokenId && origin.mode === field.mode && origin.platform === field.platform,
        )
    ) {
        return { role: 'direct' };
    }
    const token = tokens.find((definition) => definition.id === field.tokenId);
    if (!token || !['color', 'gradient'].includes(token.type)) return { role: 'other' };
    const family = parseMemberName(token.name);
    const sources = sameTheme.filter((origin) => {
        const source = tokens.find((definition) => definition.id === origin.tokenId);
        const parsed = source && parseMemberName(source.name);
        return parsed && family && parsed.group === family.group && parsed.name === family.name;
    });
    if (!sources.length) return { role: 'other' };
    // Метаданные сохраняют исходный адрес, но не причину каждой последующей записи.
    return { role: 'derived' };
};
