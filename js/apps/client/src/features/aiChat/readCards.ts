import type { AiChatMessage } from '../../api/aiChat';
import type { EditorPropertyValueDto } from '../../api/editorContracts';

export type ReadCard = {
    operation: string;
    payload: object;
    args: Record<string, unknown>;
    tenantId?: string;
};

export type Configuration = {
    appearanceId: string;
    selectedValueIds: string[];
    propertyValues: EditorPropertyValueDto[];
};

export function configuration(card: ReadCard): Configuration | undefined {
    if (card.operation !== 'component_config_get') return;
    const data = card.payload as Partial<Configuration>;
    if (
        typeof data.appearanceId === 'string' &&
        Array.isArray(data.selectedValueIds) &&
        Array.isArray(data.propertyValues)
    )
        return data as Configuration;
}

// Старые каталоги инструментов не передают tokenFormat. При нескольких платформах оставляем выбор пользователю.
function requestedFormat(text = '') {
    const formats = [
        ['swift', /\b(?:swift(?:ui)?|ios)\b/i],
        ['kotlin', /\b(?:kotlin|compose)\b/i],
        ['xml', /\bxml\b/i],
        ['react', /\breact\b/i],
    ] as const;
    const matches = formats.filter(([, pattern]) => pattern.test(text));
    return matches.length === 1 ? matches[0][0] : undefined;
}

function identity(data: Configuration, format: unknown) {
    const properties = data.propertyValues
        .map((row) =>
            JSON.stringify([
                row.propertyName,
                row.value,
                row.tokenId,
                row.tokenName,
                row.adjustment,
                [...(row.states ?? [])].sort(),
            ]),
        )
        .sort();
    return JSON.stringify([data.appearanceId, properties, format]);
}

export function readCards(messages: AiChatMessage[], turnId: string, tenantId?: string) {
    const start = messages.map((message) => message.role).lastIndexOf('user');
    const format = requestedFormat(messages[start]?.text);
    const turn = messages.slice(start + 1);
    const calls = new Map(turn.flatMap((message) => message.toolCalls ?? []).map((call) => [call.id, call.arguments]));
    const selections = new Map<string, { id: string; values: string[] }[]>();
    const redundant = new Set<string>();
    const cards: { kind: 'card'; id: string; card: ReadCard }[] = [];
    for (const { toolResult: result } of turn) {
        if (
            !result ||
            result.isError ||
            !['tokens_list', 'token_values_get', 'component_config_get'].includes(result.name)
        )
            continue;
        let payload;
        try {
            payload = JSON.parse(result.content);
        } catch {
            // Усечённый результат остаётся в текстовом ответе.
            continue;
        }
        if (!payload || typeof payload !== 'object') continue;
        const args = { ...calls.get(result.callId) };
        if (format && args.tokenFormat == null) args.tokenFormat = format;
        const card = { operation: result.name, payload, args, tenantId };
        const id = 'card-' + turnId + '-' + result.callId;
        const data = configuration(card);
        if (data) {
            const key = identity(data, args.tokenFormat);
            // Одинаковые свойства для M и для M / Rounded / Default оставляем с полным выбором.
            // Разные размеры и разные значения свойств остаются самостоятельными карточками.
            const group = selections.get(key) ?? [];
            const values = data.selectedValueIds;
            if (group.some((item) => values.every((value) => item.values.includes(value)))) continue;
            for (const item of group) {
                if (item.values.every((value) => values.includes(value))) redundant.add(item.id);
            }
            group.push({ id, values });
            selections.set(key, group);
        }
        cards.push({ kind: 'card', id, card });
    }
    return cards.filter((item) => !redundant.has(item.id));
}
