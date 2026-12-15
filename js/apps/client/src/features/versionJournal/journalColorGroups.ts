import type { DraftChangeDto, TokenDefinitionDto } from '../../api/editorContracts';
import {
    COLOR_STATES,
    STATE_LABELS,
    contextOfSubgroup,
    memberName,
    parseMemberName,
} from '../../modules/colorTokens/domain/family';
import type { JournalChangedField } from './journalFields';

const contexts = ['default', 'onlight', 'ondark', 'inverse'];
type ColorDefinition = Pick<TokenDefinitionDto, 'id' | 'name' | 'type' | 'displayName'>;
type CreatedTokenDefinition = ColorDefinition & Pick<TokenDefinitionDto, 'description' | 'enabled'>;

/** Состав создания берётся из снимка действия, а не из текущего состояния редактора. */
export const journalCreatedTokenDefinitions = (changes: DraftChangeDto[]): CreatedTokenDefinition[] =>
    changes.flatMap<CreatedTokenDefinition>((change) => {
        const value = change.currentValue;
        if (
            change.entityType !== 'token' ||
            change.operation !== 'created' ||
            !value ||
            typeof value.name !== 'string' ||
            (value.type !== 'color' && value.type !== 'gradient' && value.type !== 'shape' &&
                value.type !== 'spacing' && value.type !== 'shadow' && value.type !== 'typography' && value.type !== 'fontFamily')
        ) {
            return [];
        }
        const displayName = value.display_name ?? value.displayName;
        return [
            {
                id: change.entityId,
                name: value.name,
                type: value.type,
                displayName: typeof displayName === 'string' ? displayName : null,
                description: typeof value.description === 'string' ? value.description : null,
                enabled: value.enabled !== false,
            },
        ];
    });
interface ColorStateGroup {
    key: string;
    label: string;
    fields: JournalChangedField[];
}
interface ColorTokenGroup {
    key: string;
    label: string;
    states: Map<string, ColorStateGroup>;
}
interface ColorContextGroup {
    key: string;
    label: string;
    tokens: Map<string, ColorTokenGroup>;
}

const labels: Record<string, string> = {
    default: 'Основная',
    onlight: 'OnLight',
    ondark: 'OnDark',
    inverse: 'Inverse',
};

export const isJournalColorField = (field: JournalChangedField, tokens: TokenDefinitionDto[]) => {
    const token = tokens.find((token) => token.id === field.tokenId);
    return Boolean(token && ['color', 'gradient'].includes(token.type) && parseMemberName(token.name));
};

/** Подтемы, токены и состояния берутся из структуры семейства, без восстановления причин пересчёта. */
export const journalColorGroups = (fields: JournalChangedField[], definitions: ColorDefinition[]) => {
    const byId = new Map(definitions.map((token) => [token.id, token]));
    const byName = new Map(definitions.map((token) => [token.name, token]));
    const groups = new Map<string, ColorContextGroup>();
    const other: JournalChangedField[] = [];
    for (const field of fields) {
        const token = field.tokenId && byId.get(field.tokenId);
        const family = token && ['color', 'gradient'].includes(token.type) && parseMemberName(token.name);
        if (!family) {
            other.push(field);
            continue;
        }
        const context = contextOfSubgroup(family.subgroup) ?? 'default';
        const group: ColorContextGroup = groups.get(context) ?? {
            key: context,
            label: labels[context],
            tokens: new Map<string, ColorTokenGroup>(),
        };
        groups.set(context, group);
        const name = memberName(family, family.subgroup);
        const base = byName.get(name);
        const primary = byName.get(memberName(family, 'default'));
        const item: ColorTokenGroup = group.tokens.get(name) ?? {
            key: name,
            label: base?.displayName ?? primary?.displayName ?? base?.name ?? name,
            states: new Map<string, ColorStateGroup>(),
        };
        group.tokens.set(name, item);
        const key = family.state ?? 'default';
        const state: ColorStateGroup = item.states.get(key) ?? {
            key,
            label: family.state ? STATE_LABELS[family.state] : 'Базовое значение',
            fields: [],
        };
        item.states.set(key, state);
        state.fields.push(field);
    }
    const stateOrder: readonly string[] = ['default', ...COLOR_STATES];
    return {
        groups: [...groups.values()]
            .sort((a, b) => contexts.indexOf(a.key) - contexts.indexOf(b.key))
            .map((group) => ({
                ...group,
                tokens: [...group.tokens.values()]
                    .sort((a, b) => a.label.localeCompare(b.label))
                    .map((token) => ({
                        ...token,
                        states: [...token.states.values()].sort(
                            (a, b) => stateOrder.indexOf(a.key) - stateOrder.indexOf(b.key),
                        ),
                    })),
            })),
        other,
    };
};
