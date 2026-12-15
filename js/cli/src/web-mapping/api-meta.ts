/**
 * Web API-мета ядра: по компоненту параметры токенов ядра с аннотациями Style API (`@styleType`, `@styleProp`, …).
 * `id` — каноническое имя свойства конфигурации, `paramName` — ключ токена ядра, `state` — состояние,
 * `part` — поле составного значения (типографики). У рантайм-пропа ядра (`type: 'enum'`, словарь `runtimeProps`)
 * `values` — список допустимых значений по порядку, `default` — значение по умолчанию из этого списка.
 */
import type { CoreProp } from './core-props.ts';

export interface ApiMetaParam {
    paramName: string;
    type: string;
    id: string;
    part?: string;
    state?: string;
    values?: string[];
    default?: string;
    deprecated?: { message?: string };
}

export interface ApiMetaComponent {
    componentName: string;
    params: ApiMetaParam[];
    /** Пропсы корня ядра (`core-props.ts`); без поля допустимость вариаций по пропсам ядра не проверяется. */
    coreProps?: CoreProp[];
}

export type ApiMeta = ApiMetaComponent[];

/** Параметры ядра свойства без состояния: параметры состояний выводятся из них суффиксом `STATE_PARAM_SUFFIX`. */
export const basePropertyParams = (component: ApiMetaComponent | undefined, property: string): ApiMetaParam[] =>
    (component?.params ?? []).filter((param) => param.id === property && !param.state);

/** Тип параметра рантайм-пропа ядра: значение передаётся в `_runtimeProps` компонента, а не CSS-переменной. */
export const RUNTIME_PROP_TYPE = 'enum';

/** Рантайм-проп компонента: имя пропа ядра, допустимые значения и значение по умолчанию. */
export interface RuntimeKey {
    /** Имя свойства конфигурации (`id` меты). */
    property: string;
    /** Ключ `runtimeProps` ядра (`paramName` меты). */
    name: string;
    values: string[];
    default: string;
}

/** Рантайм-пропсы компонента из API-меты в порядке меты: параметры `enum` со списком и значением по умолчанию. */
export const runtimeKeysOf = (component: ApiMetaComponent | undefined): RuntimeKey[] =>
    (component?.params ?? [])
        .filter((param) => param.type === RUNTIME_PROP_TYPE && !param.state && param.values?.length && param.default !== undefined)
        .map((param) => ({ property: param.id, name: param.paramName, values: [...param.values!], default: param.default! }));

/** Суффикс ключа ядра для состояния: `<ключ>Hover` при наведении, `<ключ>Active` при нажатии. */
export const STATE_PARAM_SUFFIX: Readonly<Record<string, string>> = { hovered: 'Hover', pressed: 'Active' };
