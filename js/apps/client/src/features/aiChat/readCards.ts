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
    const supported = new Set(['tokens_list', 'token_values_get', 'component_config_get']);
    const results = turn
        .flatMap((message) => message.toolResult ?? [])
        .filter((result) => !result.isError && supported.has(result.name));

    const cards = results.flatMap(({ callId, name, content }) => {
        let payload: unknown;
        try {
            payload = JSON.parse(content);
        } catch {
            // Усечённый результат остаётся в текстовом ответе.
            return [];
        }
        if (!payload || typeof payload !== 'object') return [];
        const args = { ...calls.get(callId) };
        if (format && args.tokenFormat == null) args.tokenFormat = format;
        const card: ReadCard = { operation: name, payload, args, tenantId };
        return [{ kind: 'card' as const, id: 'card-' + turnId + '-' + callId, card }];
    });

    // В каждой группе одинаковых свойств сначала рассматриваем самые полные выборки.
    // M / Rounded / Default покрывает M, но не S. В ленте сохраняем порядок вызовов.
    const selections = cards.flatMap(({ id, card }) => {
        const data = configuration(card);
        if (!data) return [];
        return [{ id, key: identity(data, card.args.tokenFormat), values: data.selectedValueIds }];
    });
    selections.sort((a, b) => b.values.length - a.values.length);
    const redundant = new Set<string>();
    const groups = new Map<string, string[][]>();
    for (const { id, key, values } of selections) {
        const group = groups.get(key) ?? [];
        if (group.some((previous) => values.every((value) => previous.includes(value)))) {
            redundant.add(id);
        } else {
            group.push(values);
            groups.set(key, group);
        }
    }
    return cards.filter((item) => !redundant.has(item.id));
}
