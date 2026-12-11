import { Fragment, useEffect, useState, useId } from 'react';
import {
    ArrowBackOutline,
    DisclosureRightOutline,
    LinkBrokenChainOutline,
    LinkOutline,
    TrashOutline,
} from '@salutejs/sdds-icons/16';

import {
    COLOR_CONTEXTS,
    type ColorContext,
    type ColorFieldValue,
    type ColorTokenView,
    type NativePlatform,
    type PaintPlatform,
    type SaveStatus,
} from '../../../modules/colorTokens';
import { parseField, type FieldId } from '../colorTokenEditor';
import {
    InspectorHeader,
    TokenPlatformTabs,
    platformPanelAttributes,
    type TokenPlatform,
    SectionHeader,
    TokenEnabledButton,
    TokenEnabledNotice,
    useTokenEnabled,
    usePersistedOpen,
} from '../../../components/tokenWorkspace';
import { ColorField } from './ColorField';
import { PublishedWarning } from './ColorTokenTree';

const SUBTHEMES_OPEN_KEY = 'dsb.inspector.subthemes.open';

/** Поле подтемы (`ondark-light`), а не режима (`light`, `dark`). */
const isContextField = (field: string) => parseField(field as FieldId).context !== null;

const CONTEXT_LABELS: Record<ColorContext, string> = { ondark: 'OnDark', onlight: 'OnLight', inverse: 'Inverse' };
export const PLATFORM_LABELS: Record<PaintPlatform, string> = { web: 'Web', ios: 'iOS', android: 'Android' };

const LINKED_TIP =
    'Связь с Modes включена: подтема наследует значения режимов. Нажмите, чтобы разорвать связь и задать свои значения.';
const UNLINKED_TIP =
    'Связь отключена: используются свои значения. Нажмите, чтобы вернуть наследование из Modes и сбросить значения подтемы.';

/** Открытый выбор цвета: поле и платформа строки (web — верхнее поле). */
export interface PickerTarget {
    field: FieldId;
    platform: PaintPlatform;
}

interface InspectorProps {
    view: ColorTokenView;
    editable: boolean;
    canDelete: boolean;
    openPicker: PickerTarget | null;
    invalidField: PickerTarget | null;
    /** Получает кнопку цвета поля с открытым выбором цвета. */
    pickerAnchor?: (node: HTMLElement | null) => void;
    save: SaveStatus;
    onOpenPicker: (target: PickerTarget) => void;
    onCommit: (target: PickerTarget, value: string) => void;
    onOpacity: (target: PickerTarget, percent: number) => void;
    /** Конкретная платформа инспектора; общая область задаётся отдельно через editingPlatform. */
    platform: PaintPlatform;
    editingPlatform?: TokenPlatform;
    onSelectPlatform?: (platform: TokenPlatform) => void;
    onRelink: (context: ColorContext) => void;
    /** Разрыв связи подтемы: значения остаются, но перестают меняться вслед за режимами. */
    onUnlink: (context: ColorContext) => void;
    onResetContexts: () => void;
    onDelete: () => void;
    onFill: () => void;
    onRetry: () => void;
    /** Переименование токена: отказ бросает ошибку с текстом для поля имени. */
    onRename: (label: string) => Promise<void>;
    /** Описание токена, общее для семейства: отказ бросает ошибку с текстом для поля описания. */
    onDescribe?: (description: string) => Promise<void>;
    /** Компоненты, где используется токен; `null` — список неизвестен, подтверждение спрашивается всегда. */
    components: readonly string[] | null;
    /** Включает или отключает всё семейство токена. */
    onToggleEnabled: (enabled: boolean) => Promise<void>;
    /** Сброс изменений токена в черновике; без него кнопки сброса нет. */
    onReset?: () => void;
    resetDisabled?: boolean;
    /** Подпись адреса недопустимого значения `<токен>:<platform>:<mode>`: подтема, платформа и режим. */
    addressLabel: (address: string) => string;
    /** Переключатель «По формуле» состояния. */
    onStateFormula?: (formula: boolean) => void;
}

/** Инспектор токена по `tokenInspector` прототипа. */
export const ColorTokenInspector = (props: InspectorProps) => {
    const { view, canDelete, openPicker, save } = props;
    const platformPanelId = useId();
    const state = view.state;
    const allPlatforms = props.editingPlatform === 'all';
    const deleteLabel = state ? 'Удалить состояние' : 'Удалить токен';
    const editableHeader = props.editable && !state;
    // Состояние по формуле правится только через значение токена.
    const editable = props.editable && !(state && view.formula);
    // Поле имени открыто: у опубликованного токена рядом предупреждение, что новое имя изменит переменную пакета.
    const [naming, setNaming] = useState(false);
    useEffect(() => setNaming(false), [view.id]);
    const enabledToggle = useTokenEnabled({
        subject: view.id,
        enabled: view.enabled,
        editable,
        components: props.components,
        save: props.onToggleEnabled,
    });
    // Подтемы меняются по связи с режимами, поэтому секция свёрнута, пока её не раскроют для переопределения. Ошибка
    // сохранения подтемы раскрывает её, иначе поле ошибки было бы скрыто; дальше секцию можно снова свернуть. Выбор
    // цвета открывается только из видимого поля.
    const [subthemesOpen, setSubthemesOpen] = usePersistedOpen(SUBTHEMES_OPEN_KEY);
    // Раскрытие из-за ошибки не запоминается: свёрнутая по умолчанию секция остаётся такой на других токенах.
    const [forcedOpen, setForcedOpen] = useState(false);
    const subthemeIssue = view.issues.some((issue) => isContextField(issue.field));
    const invalidField = props.invalidField?.field ?? 'light';
    useEffect(() => setForcedOpen(isContextField(invalidField)), [invalidField, view.id]);
    const subthemesShown = subthemesOpen || forcedOpen;
    const isNameField = (target: EventTarget) =>
        target instanceof HTMLInputElement && target.getAttribute('aria-label') === 'Имя токена';

    /** Ошибка значения под полем: проверка значения или отказ сервера по этому полю и платформе. */
    const message = (id: FieldId, platform: PaintPlatform) => {
        if (props.invalidField?.field === id && props.invalidField.platform === platform && save.error)
            return save.error.message;
        return platform === 'web' ? (view.issues.find((issue) => issue.field === id)?.message ?? null) : null;
    };

    /**
     * Поле значения Light или Dark выбранной в предпросмотре платформы. Без своего значения iOS или Android поле
     * показывает значение Web, из которого платформа строится; правка записывает своё значение платформы, а «×»
     * снова строит его из Web. У связанной подтемы «×» нет: она наследует значения платформ режима.
     */
    const field = (id: FieldId, label: string, value: ColorFieldValue, name: string) => {
        const platform = props.platform;
        // Поле показывает фактическое значение выбранной платформы.
        const native = platform as NativePlatform;
        const values = [
            value,
            value.native?.ios ?? value.platforms.ios ?? value,
            value.native?.android ?? value.platforms.android ?? value,
        ];
        const normalized = (field: ColorFieldValue) => {
            const canonical = (value: string) => value.toUpperCase().replace(/#([0-9A-F]{6})FF\b/g, '#$1');
            if (field.paint?.kind !== 'gradient') return canonical(field.value);
            return JSON.stringify(field.paint.model, (_, value: unknown) =>
                typeof value === 'number'
                    ? Math.round(value * 10000) / 10000
                    : typeof value === 'string'
                      ? canonical(value)
                      : value,
            );
        };
        const mixed = allPlatforms && values.some((field) => normalized(field) !== normalized(value));
        const mixedOpacity = allPlatforms && values.some((field) => field.opacity !== value.opacity);
        const own = value.platforms[native];
        // Построенное из Web поле показывает ошибки значения Web: его правят на Web.
        const shown = platform;
        const target = { field: id, platform };
        const platformName = platform === 'web' ? name : `${name}, ${PLATFORM_LABELS[platform]}`;
        return (
            <ColorField
                key={`${id}:${props.editingPlatform ?? platform}`}
                mixed={mixed}
                mixedOpacity={mixedOpacity}
                hideOpacity={allPlatforms && values.some((field) => field.kind === 'gradient')}
                label={label}
                name={platformName}
                value={value.native?.[native] ?? own ?? value}
                editable={editable}
                pickerOpen={openPicker?.field === id && openPicker.platform === platform}
                invalid={props.invalidField?.field === id && props.invalidField.platform === shown}
                message={message(id, shown)}
                pickerAnchor={props.pickerAnchor}
                onOpenPicker={() => props.onOpenPicker(target)}
                onCommit={(next) => props.onCommit(target, next)}
                onOpacity={(percent) => props.onOpacity(target, percent)}
            />
        );
    };
    return (
        <>
            <div
                className="ct-inspector-head"
                onFocus={(event) => isNameField(event.target) && setNaming(true)}
                onBlur={(event) => isNameField(event.target) && setNaming(false)}
            >
                <InspectorHeader
                    // Поля имени и описания принадлежат токену: другой токен открывает их заново.
                    key={view.id}
                    title={view.displayName}
                    // Имя, описание, отключение и сброс принадлежат всему семейству: у состояния их правят в токене.
                    description={state ? '' : view.description}
                    onRename={editableHeader ? props.onRename : undefined}
                    onDescribe={editableHeader ? props.onDescribe : undefined}
                    onReset={state ? undefined : props.onReset}
                    resetDisabled={!props.editable || props.resetDisabled}
                    actions={
                        <>
                            {naming && view.publishedIn && <PublishedWarning version={view.publishedIn} />}
                            {!state && <TokenEnabledButton toggle={enabledToggle} />}
                            {canDelete && (
                                <button
                                    type="button"
                                    className="tw-icon-button"
                                    title={deleteLabel}
                                    aria-label={deleteLabel}
                                    onClick={props.onDelete}
                                >
                                    <TrashOutline />
                                </button>
                            )}
                        </>
                    }
                />
            </div>
            {props.onSelectPlatform && (
                <TokenPlatformTabs
                    platform={props.editingPlatform ?? props.platform}
                    onSelect={props.onSelectPlatform}
                    panelId={platformPanelId}
                />
            )}
            <div
                {...platformPanelAttributes(
                    platformPanelId,
                    props.editingPlatform ?? props.platform,
                    Boolean(props.onSelectPlatform),
                )}
            >
                {!state && <TokenEnabledNotice toggle={enabledToggle} name={view.displayName} />}
                {state && (
                    <section className="ct-inspector-section tw-section ct-state-formula">
                        <label className="ct-formula-switch">
                            <input
                                type="checkbox"
                                role="switch"
                                checked={Boolean(view.formula)}
                                disabled={!props.editable || !view.formulaAvailable}
                                onChange={(event) => props.onStateFormula?.(event.target.checked)}
                            />
                            <span>По формуле</span>
                        </label>
                        <p className="ct-formula-note">
                            {!view.formulaAvailable
                                ? 'Для группы нет формулы'
                                : view.formula
                                  ? 'Значения считаются от значений токена'
                                  : 'Значения заданы вручную'}
                        </p>
                    </section>
                )}
                {view.incomplete && (
                    <div className="ct-banner" role="status">
                        <span>Нет значений в этой теме</span>
                        {editable && (
                            <button type="button" className="ct-inline-action" onClick={props.onFill}>
                                Заполнить
                            </button>
                        )}
                    </div>
                )}
                <section className="ct-inspector-section tw-section">
                    <SectionHeader title="Темы по умолчанию" />
                    {field('light', 'Light', view.modes.light, 'Light')}
                    {field('dark', 'Dark', view.modes.dark, 'Dark')}
                </section>
                <section className="ct-inspector-section tw-section">
                    <SectionHeader
                        title={
                            <button
                                type="button"
                                className="ct-section-toggle"
                                aria-expanded={subthemesShown}
                                onClick={() => {
                                    setForcedOpen(false);
                                    setSubthemesOpen(!subthemesShown);
                                }}
                            >
                                <DisclosureRightOutline />
                                <span>Подтемы</span>
                                {subthemeIssue && (
                                    <i
                                        className="ct-section-issue"
                                        role="img"
                                        aria-label="Есть ошибка в подтемах"
                                        title="Есть ошибка в подтемах"
                                    />
                                )}
                            </button>
                        }
                        actions={
                            <button
                                type="button"
                                className="tw-icon-button"
                                title="Сбросить подтемы"
                                aria-label="Сбросить подтемы"
                                disabled={!editable}
                                onClick={props.onResetContexts}
                            >
                                <ArrowBackOutline aria-hidden="true" focusable="false" />
                            </button>
                        }
                    />
                    {subthemesShown &&
                        COLOR_CONTEXTS.map((context) => {
                            const { linked, values } = view.contexts[context];
                            return (
                                <Fragment key={context}>
                                    <SectionHeader
                                        title={CONTEXT_LABELS[context]}
                                        actions={
                                            <button
                                                type="button"
                                                className={`tw-icon-button context-link-toggle ${linked ? 'is-linked' : 'is-unlinked'}`}
                                                title={linked ? LINKED_TIP : UNLINKED_TIP}
                                                aria-label={
                                                    linked ? 'Связь с Modes включена' : 'Связь с Modes отключена'
                                                }
                                                aria-pressed={linked}
                                                disabled={!editable}
                                                onClick={() => (linked ? props.onUnlink : props.onRelink)(context)}
                                            >
                                                {linked ? <LinkOutline /> : <LinkBrokenChainOutline />}
                                            </button>
                                        }
                                    />
                                    {field(`${context}-light`, 'Light', values.light, 'Light')}
                                    {field(`${context}-dark`, 'Dark', values.dark, 'Dark')}
                                </Fragment>
                            );
                        })}
                </section>
            </div>
        </>
    );
};
