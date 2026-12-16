import type {
    ComponentDto,
    EditorContextKey,
    EditorPropertyValueDto,
    TokenDefinitionDto,
} from '../../api/editorContracts';
import { componentStructureRepository } from '../../api/componentStructureRepository';
import { apiRoot } from '../../api/editorHttp';
import { http } from '../../api/http';
import { tokenRepository } from '../../api/tokenRepository';
import { configuration, type Configuration, type ReadCard } from './readCards';

const previewFields = new Set([
    'height',
    'minHeight',
    'width',
    'minWidth',
    'maxWidth',
    'paddingTop',
    'paddingBottom',
    'paddingStart',
    'paddingEnd',
    'iconMargin',
    'valueMargin',
    'shape',
    'backgroundColor',
    'labelColor',
    'valueColor',
    'focusColor',
    'labelStyle',
]);

async function resolveRows(context: EditorContextKey, properties: EditorPropertyValueDto[], signal: AbortSignal) {
    const rows = properties.filter((row) => previewFields.has(row.propertyName));
    const tokenIds = new Set(rows.flatMap((row) => (row.tokenId ? [row.tokenId] : [])));
    const label = rows.find((row) => row.propertyName === 'labelStyle' && !row.tokenId && !row.states?.length)?.value;
    let typography: string | undefined;
    if (label) {
        const root = apiRoot(context.projectId, context.designSystemId);
        const { data } = await http.get<TokenDefinitionDto[]>(root + '/tokens', {
            params: { version: 'draft', type: 'typography', query: label },
            signal,
        });
        // query ищет подстроку и в описаниях. Принимаем только точное имя или его экранную версию.
        const byName = new Map(data.map((token) => [token.name, token.id]));
        const candidates = label.startsWith('screen-')
            ? [label]
            : [label, 'screen-s.' + label, 'screen-m.' + label, 'screen-l.' + label];
        typography = candidates.map((name) => byName.get(name)).find(Boolean);
        if (typography) tokenIds.add(typography);
    }
    const tokens = tokenIds.size
        ? ((await tokenRepository.loadValuesByTenant(context, [...tokenIds], signal)).get(context.tenantId) ?? [])
        : [];
    return rows.map(({ propertyName: name, states, tokenId, value }) => {
        const id = tokenId ?? (name === 'labelStyle' ? typography : undefined);
        if (!id) return { name, states, value: name === 'labelStyle' ? undefined : value };
        const web = tokens.filter((token) => token.tokenId === id && token.platform === 'web');
        const resolved = (web.find((token) => token.mode === 'light') ?? web.find((token) => token.mode == null))
            ?.value;
        return { name, states, value: Array.isArray(resolved) && resolved.length === 1 ? resolved[0] : resolved };
    });
}

// Права и тема берутся из портала. В iframe передаём только готовые значения для выбранной конфигурации.
export async function readCardPreview(
    card: ReadCard,
    projectId: string,
    designSystemId: string,
    parentSignal: AbortSignal,
) {
    const data = configuration(card);
    const title = 'Конфигурация компонента';
    if (!data || !/^[\w-]+$/.test(data.appearanceId))
        return { title, reason: 'Не определена конфигурация компонента.' };
    if (!card.tenantId) return { title, reason: 'Для предпросмотра откройте тему дизайн-системы.' };
    const context = { projectId, designSystemId, tenantId: card.tenantId };
    const root = apiRoot(projectId, designSystemId);
    const controller = new AbortController();
    const { signal } = controller;
    const abort = () => controller.abort();
    parentSignal.addEventListener('abort', abort, { once: true });
    const timer = setTimeout(abort, 10000);
    let reason = 'Не удалось загрузить конфигурацию и каталог веб-компонентов.';
    try {
        const [model, components] = await Promise.all([
            componentStructureRepository.loadModel(context, data.appearanceId, signal),
            http.get<ComponentDto[]>(root + '/components', {
                params: { version: 'draft', name: 'Button', platform: 'web' },
                signal,
            }),
        ]);
        if (model.appearance.id !== data.appearanceId || model.appearance.designSystemId !== designSystemId) {
            return { title, reason: 'Конфигурация не принадлежит текущей дизайн-системе.' };
        }
        if (
            !components.data.some(
                (c) => c.id === model.appearance.componentId && c.name === 'Button' && c.platform === 'web',
            )
        ) {
            return { title, reason: 'В чате предпросмотр доступен только для веб-компонента Button.' };
        }
        const variants = model.axes.flatMap((axis) => axis.values.filter((v) => data.selectedValueIds.includes(v.id)));
        if (variants.length !== data.selectedValueIds.length) {
            return { title, reason: 'Выбранные вариации отсутствуют в текущей конфигурации Button.' };
        }
        const button = ['Button', ...variants.map((v) => v.name)].join(' · ');
        let properties = data.propertyValues;
        if (Array.isArray(card.args.propertyNames)) {
            // Отдельно дочитываем геометрию и цвета, не расширяя таблицу запрошенных свойств.
            const params = new URLSearchParams({ version: 'draft' });
            for (const id of data.selectedValueIds) params.append('selectedValueId', id);
            const url = root + '/appearances/' + data.appearanceId + '/resolved-properties';
            reason = 'Не удалось загрузить полную конфигурацию Button для выбранных вариаций.';
            const full = await http.get<Configuration>(url, { params, signal });
            properties = full.data.propertyValues;
        }
        reason = 'Не удалось загрузить значения веб-токенов выбранной темы.';
        const rows = await resolveRows(context, properties, signal);
        if (!rows.some((row) => !row.states?.length && row.value != null)) {
            return { title: button, reason: 'Для выбранных вариаций нет базовых значений Button в этой теме.' };
        }
        return { title: button, mode: 'light', rows };
    } catch {
        return { title, reason: signal.aborted ? 'Время ожидания данных для предпросмотра истекло.' : reason };
    } finally {
        clearTimeout(timer);
        parentSignal.removeEventListener('abort', abort);
    }
}
