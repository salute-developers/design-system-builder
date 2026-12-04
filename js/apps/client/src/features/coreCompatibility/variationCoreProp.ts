import type { VariationCorePropDetails } from '../../api/coreCompatibilityRepository';

const quoted = (values: readonly string[] = []) => values.map((value) => `«${value}»`).join(', ');

/**
 * Почему вариация не подходит пропу компонента в библиотеке: имя вариации в коде — проп компонента, имя значения — его
 * значение. Тот же текст у отказа записи `VARIATION_CORE_PROP_CONFLICT` и у проблемы совместимости.
 */
export const variationCorePropText = (details?: VariationCorePropDetails | null): string => {
    const prop = details?.coreProp ? `«${details.coreProp}»` : 'компонента';
    switch (details?.kind) {
        case 'values':
            return `Значения ${quoted(details.styles)} не подходят свойству ${prop} в библиотеке: допустимы ${quoted(details.allowed)}`;
        case 'boolean':
            return `Свойство ${prop} в библиотеке — флаг: у вариации может быть только значение «true»`;
        default:
            return `Имя занято свойством ${prop} компонента в библиотеке: переименуйте вариацию`;
    }
};
