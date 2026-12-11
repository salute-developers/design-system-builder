import type { CoreIssue } from '../../api/coreCompatibilityRepository';
import type { PropertySource } from '../../pages/components/features/ComponentInspector/inspectorModel';
import { toComponentRoute } from '../../composePreview';

import { variationCorePropText } from './variationCoreProp';

const coreIssueMessages: Record<string, string> = {
    CORE_COMPONENT_REMOVED: 'Компонент отсутствует в выбранной библиотеке',
    CORE_SELECTION_REQUIRED: 'Для платформы не выбрана версия библиотеки',
    CORE_PROPERTY_REMOVED: 'Свойство отсутствует в выбранной версии библиотеки.',
    CORE_STATE_REMOVED: 'Сохранённое состояние недоступно',
    CORE_STATE_SET_UNSUPPORTED: 'Выбранная версия библиотеки не поддерживает этот набор состояний свойства',
    CORE_VALUE_TYPE_CONFLICT: 'Сохранённое значение не подходит типу свойства',
    CORE_ENUM_VALUE_UNAVAILABLE: 'Значения нет в списке выбранной версии библиотеки',
    CORE_PLATFORM_PARAM_REMOVED: 'Платформенный параметр недоступен',
    CORE_PROPERTY_DEPRECATED: 'Свойство устарело',
    CORE_TOKEN_UNAVAILABLE: 'Токен отсутствует или отключён',
    CORE_COMPONENT_REFERENCE_UNAVAILABLE: 'Вложенное оформление недоступно',
    CORE_COMPONENT_TARGET_CONFLICT: 'Свойство не допускает выбранный вложенный компонент',
    CORE_VARIATION_PROP_CONFLICT: 'Вариация не подходит свойству компонента в выбранной версии библиотеки',
};
/** Текст проблемы: у вариации — с причиной из `details`, у остальных — по коду. */
export const coreIssueText = (issue: CoreIssue) =>
    issue.code === 'CORE_VARIATION_PROP_CONFLICT'
        ? variationCorePropText(issue.details)
        : (coreIssueMessages[issue.code] ?? issue.code);
export const issueScope = (issue: CoreIssue) =>
    issue.location.variationName
        ? `Вариация ${issue.location.variationName}`
        : [
              issue.location.appearanceName ?? 'default',
              issue.location.styleLabels.join(' + ') || 'База',
              issue.location.states.join(' + ') || 'Без состояния',
          ].join(' · ');
export const issueValue = (issue: CoreIssue) => {
    const v = issue.storedValue;
    return v?.tokenId
        ? `${v.tokenName ?? v.tokenId} (токен)`
        : v?.targetAppearanceId
          ? `${v.targetAppearanceId} · ${v.targetStyleIds.join(', ')}`
          : (v?.literal ?? 'Не задано');
};
export const sameStyles = (a: readonly string[], b: readonly string[]) =>
    a.length === b.length && a.every((id) => b.includes(id));
/** Проблема уровня вариации (`CORE_VARIATION_PROP_CONFLICT`): относится к вариации, а не к значению свойства. */
export const isVariationIssue = (issue: CoreIssue) => Boolean(issue.location.variationId);
/** Проблема вариации не сопоставляется ни с одним источником значений: её место — «Структура», не свойства. */
export const issueMatchesSource = (issue: CoreIssue, source: PropertySource) =>
    !isVariationIssue(issue) &&
    sameStyles(
        issue.location.styleIds,
        source.kind === 'invariant' ? [] : source.kind === 'style' ? [source.styleID] : source.styleIDs,
    );
export const issueNodeId = (issue: CoreIssue) => `core-assignment-${encodeURIComponent(issue.issueId)}`;
/** Ссылка не зависит от состояния React: оформление и issueId восстанавливаются после обновления страницы. */
export const issueEditorHref = (issue: CoreIssue, base: string, search: string) => {
    const q = new URLSearchParams(search);
    q.delete('diagnosticComponentId');
    q.delete('diagnosticPlatform');
    q.set('issueId', issue.issueId);
    q.set('section', 'style');
    q.delete('variation');
    if (issue.location.appearanceId) q.set('configuration', issue.location.appearanceId);
    else if (!isVariationIssue(issue)) q.delete('configuration');
    if (isVariationIssue(issue)) {
        // Вариация вне оформлений открывается в текущем оформлении: параметр `configuration` не трогаем.
        q.set('section', 'tree');
        q.set('variation', issue.location.variationId!);
    }
    if (issue.code === 'CORE_SELECTION_REQUIRED') {
        q.set('section', 'core');
        return `${base.replace(/\/themes\/[^/]+$/, '')}/settings?${q}`;
    }
    if (!['web', 'compose'].includes(issue.location.platform)) return `${base}/validation?${q}`;
    return `${base}/components/${toComponentRoute(issue.location.platform as 'web' | 'compose', issue.location.componentName)}?${q}`;
};

/** Подпись перехода к месту проблемы в редакторе. */
export const issueJumpLabel = (issue: CoreIssue, fallback: string) =>
    isVariationIssue(issue) ? 'Перейти к вариации' : issue.location.propertyId ? 'Перейти к свойству' : fallback;

export const formatProblemCount = (count: number) => {
    const form = new Intl.PluralRules('ru').select(count);
    const forms: Record<string, string> = { one: 'проблема', few: 'проблемы' };
    return `${count} ${forms[form] ?? 'проблем'}`;
};
export const validationLabel = (count: number) => `Валидация (${formatProblemCount(count)})`;

const compatibilityStates = {
    unavailable: {
        label: 'Недоступна',
        message: 'Не удалось проверить совместимость с выбранными версиями библиотек.',
    },
    loading: { label: 'Проверяем…', message: 'Проверяем совместимость с выбранными версиями библиотек.' },
    blocked: { label: 'Есть проблемы', message: 'Публикация недоступна до исправления проблем совместимости.' },
    compatible: { label: 'Совместимо', message: 'Блокирующих проблем совместимости нет.' },
};

export const compatibilityStatus = (report?: { blockingCount: number }, error?: string) => {
    if (error) return compatibilityStates.unavailable;
    if (!report) return compatibilityStates.loading;
    return report.blockingCount > 0 ? compatibilityStates.blocked : compatibilityStates.compatible;
};
