import { useState, useId } from 'react';
import { TrashOutline } from '@salutejs/sdds-icons/16';

import {
    FieldMessage,
    fieldClass,
    InspectorHeader,
    TokenPlatformTabs,
    platformPanelAttributes,
    instancesLabel,
    SectionHeader,
    TokenEnabledButton,
    TokenEnabledNotice,
    useTokenEnabled,
    type TokenPlatform,
} from '../../../components/tokenWorkspace';
import {
    withAllPlatformLayers,
    parsePx,
    PLATFORM_LABELS,
    RANGES,
    validatePx,
    type DimensionToken,
    type NativePlatform,
    type SaveStatus,
    type ShadowLayer,
    type ShadowToken,
    type SizeToken,
    type LayerScope,
    type SizeTokenOperationError,
    type SizeTokenValue,
} from '../../../modules/sizeTokens';
import { derivedLabel, derivedValue } from './SizeTokenBoard';
import { CommitInput } from './fields';
import { ShadowLayers } from './ShadowLayers';

const PLATFORM_ORDER: readonly NativePlatform[] = ['ios', 'android'];

interface InspectorProps {
    /** Токен с несохранёнными правками. */
    token: SizeToken;
    /** Блок «В других темах» перед разделом «Влияние». */
    otherThemes?: import('react').ReactNode;
    /** Последнее сохранённое значение токена. */
    saved: SizeToken;
    editable: boolean;
    /** Открыта опубликованная версия: только чтение. */
    published: boolean;
    canDelete: boolean;
    /** Описание токена из определения; `onDescribe` — его правка в шапке, у Viewer её нет. */
    description: string;
    onDescribe?: (value: string) => Promise<void>;
    /** Признак `enabled` определения токена и его смена; отключённого токена нет в пакете. */
    enabled: boolean;
    onToggleEnabled: (enabled: boolean) => Promise<void>;
    /** Переименование двойным щелчком по имени в шапке: правится полное имя, префикс раздела можно не вводить. */
    onRename?: (value: string) => Promise<void>;
    /** Сброс изменений токена в черновике (подключается снаружи); без него кнопки нет. */
    onReset?: () => void;
    resetDisabled?: boolean;
    save: SaveStatus;
    /** Ошибка операции другого токена, создания или удаления; такие операции повторяются автоматически. */
    otherError: SizeTokenOperationError | null;
    /** Название ступени палитры цвета слоя тени («Gray 900») или `null` у HEX. */
    colorLabel: (layer: ShadowLayer) => string | null;
    /** Открытый выбор цвета слоя тени. */
    picker: { scope: LayerScope; index: number } | null;
    onOpenPicker: (scope: LayerScope, index: number) => void;
    onChange: (change: (value: SizeTokenValue) => SizeTokenValue) => void;
    onDelete: () => void;
    onRetry: () => void;
    onOpenComponent: (name: string) => void;
    /** Платформа предпросмотра: поля показывают и правят значения этой платформы. */
    platform: Exclude<TokenPlatform, 'all'>;
    allPlatforms?: boolean;
    editingPlatform?: TokenPlatform;
    onSelectPlatform?: (platform: TokenPlatform) => void;
}

/** Статус сохранения под шапкой инспектора: у раздела нет шапки рабочей области (осознанное отступление). */
/** Строка статуса сохранения по состоянию очереди: подпись и класс; «Сохранено» с ошибкой другой операции — своя. */
const SAVE_LINE: Record<SaveStatus['state'], { label: string; className: string }> = {
    saved: { label: 'Сохранено', className: '' },
    pending: { label: 'Сохранение…', className: 'is-saving' },
    saving: { label: 'Сохранение…', className: 'is-saving' },
    error: { label: 'Не сохранено', className: 'is-error' },
};
const SAVED_WITH_OTHER_ERROR = { label: 'Не все правки сохранены', className: '' };

const SaveLine = ({ save, otherError, onRetry }: Pick<InspectorProps, 'save' | 'otherError' | 'onRetry'>) => {
    const line = save.state === 'saved' && otherError ? SAVED_WITH_OTHER_ERROR : SAVE_LINE[save.state];
    // Ошибка другой операции красит строку при любом состоянии своей очереди.
    const otherFailed = otherError === null ? '' : 'is-error';
    // «Повторить» отправляет сразу операцию, которая иначе повторится автоматически; отказ проверки не повторяется.
    const retryable = save.state === 'error' ? Boolean(save.error?.retryable) : otherError !== null;
    return (
        <div className="st-save-row">
            <span
                className={`st-save ${line.className} ${otherFailed}`}
                role="status"
                data-testid="size-tokens-save-status"
            >
                {line.label}
                {retryable && (
                    <button type="button" className="st-inline-action" onClick={onRetry}>
                        Повторить
                    </button>
                )}
            </span>
        </div>
    );
};

/** Секция «Влияние»: компоненты дизайн-системы, которые используют токен. */
const Impact = ({ token, onOpenComponent }: { token: SizeToken; onOpenComponent: (name: string) => void }) => {
    const list = [...token.components].sort((a, b) => b.count - a.count || a.name.localeCompare(b.name));
    const total = list.reduce((sum, item) => sum + item.count, 0);
    return (
        <>
            <section className="st-section tw-section" data-testid="size-token-impact">
                <SectionHeader title="Влияние" />
                <div className="st-row tw-list-row">
                    <span>Компоненты</span>
                    <b>{list.length}</b>
                </div>
                {!list.length && <p className="st-note">Токен не используется в компонентах дизайн-системы.</p>}
            </section>
            {list.length > 0 && (
                <section className="st-section tw-section">
                    <SectionHeader title={`Список компонентов · ${instancesLabel(total)}`} />
                    {list.map((item) => (
                        <button
                            key={item.name}
                            type="button"
                            className="st-row st-row-link tw-list-row is-link"
                            title={`Открыть компонент ${item.name}`}
                            onClick={() => onOpenComponent(item.name)}
                        >
                            <span>{item.name}</span>
                            <b>{item.count}</b>
                        </button>
                    ))}
                </section>
            )}
        </>
    );
};

/** Ошибка сервера `INVALID_SIZE_VALUE` у поля с путём [field] или вложенным в него. */
const serverErrorOf = (save: SaveStatus) => (field: string) => {
    const error = save.state === 'error' ? save.error : null;
    if (!error || error.kind !== 'invalid' || !error.field) return null;
    return error.field === field || error.field.startsWith(`${field}.`) || error.field.startsWith(`${field}[`)
        ? error.message
        : null;
};

/** Поля, к которым привязываются ошибки сервера; ошибка другого поля показывается баннером. */
const knownField = (token: SizeToken, field: string | null) =>
    field !== null &&
    (token.kind === 'shadow'
        ? /^(layers\[\d+\]|platforms\.(ios|android)\.layers\[\d+\]|fallbackElevation)/.test(field)
        : /^(valuePx|platforms\.(ios|android))$/.test(field));

/** Предупреждение о значениях платформ, которые отличаются от веба без своего значения. */
const DimensionBody = ({
    token,
    saved,
    editable,
    save,
    platform,
    allPlatforms,
    onChange,
}: {
    token: DimensionToken;
    saved: DimensionToken;
    editable: boolean;
    save: SaveStatus;
    platform: Exclude<TokenPlatform, 'all'>;
    onChange: InspectorProps['onChange'];
    allPlatforms?: boolean;
}) => {
    const [errors, setErrors] = useState<Record<string, string | null>>({});
    const setError = (key: string, message: string | null) => setErrors((current) => ({ ...current, [key]: message }));
    const serverError = serverErrorOf(save);
    const range = RANGES[token.kind];
    const validate = (raw: string) => validatePx(raw, range);
    // Поле показывает значение платформы предпросмотра: Web, своё значение iOS или Android или значение Web, из
    // которого платформа строится. Правка такого значения делает его своим значением платформы.
    const fieldPath = platform === 'web' ? 'valuePx' : `platforms.${platform}`;
    const mixed = Boolean(
        allPlatforms &&
        PLATFORM_ORDER.some((item) => (token.platforms[item] ?? token.native[item] ?? token.valuePx) !== token.valuePx),
    );
    const setDimension = (change: (value: Extract<SizeTokenValue, { kind: 'dimension' }>) => SizeTokenValue) =>
        onChange((value) => (value.kind === 'dimension' ? change(value) : value));
    const valueError = errors[fieldPath] ?? serverError(fieldPath);
    return (
        <>
            <section className="st-section tw-section">
                <SectionHeader title={token.kind === 'radius' ? 'Радиус' : 'Отступ'} />
                <div className="st-field-block tw-field-block">
                    <label className="st-field-label tw-field-label" htmlFor={`size-value-${token.tokenId}`}>
                        Значение, px
                    </label>
                    <div className="st-field-row tw-field-line">
                        {token.fullRounding ? (
                            <input
                                id={`size-value-${token.tokenId}`}
                                className={`st-input ${fieldClass()}`}
                                value="Full"
                                aria-label="Значение, px"
                                disabled
                                readOnly
                            />
                        ) : (
                            <CommitInput
                                id={`size-value-${token.tokenId}`}
                                className={`st-input ${fieldClass(valueError ? 'error' : null)}`}
                                aria-label="Значение, px"
                                mixed={mixed}
                                aria-invalid={Boolean(valueError)}
                                value={String(
                                    (platform === 'web'
                                        ? token.valuePx
                                        : (token.platforms[platform] ?? token.native[platform] ?? token.valuePx)) ?? '',
                                )}
                                disabled={!editable}
                                validate={validate}
                                onIssue={(message) => setError(fieldPath, message)}
                                onCommit={(raw) =>
                                    setDimension((value) =>
                                        platform !== 'web'
                                            ? {
                                                  ...value,
                                                  platforms: { ...value.platforms, [platform]: parsePx(raw) },
                                              }
                                            : { ...value, valuePx: parsePx(raw) },
                                    )
                                }
                            />
                        )}
                    </div>
                    {valueError && <FieldMessage>{valueError}</FieldMessage>}
                </div>
                {token.fullRounding && (
                    <p className="st-note">Полное скругление: форма пилюли при любой высоте. Значение не задаётся.</p>
                )}
            </section>

            {token.kind === 'radius' && token.derived.length > 0 && (
                <section className="st-section tw-section" data-testid="derived-section">
                    <SectionHeader title="Вычисляемые" />
                    {token.derived.map((item) => (
                        <div key={item.offsetPx} className="st-derived-line">
                            <b>{derivedLabel(token, item.offsetPx)}</b>
                            <b>{derivedValue(token, item.offsetPx)} px</b>
                            <small>
                                {item.usages
                                    .map((usage) =>
                                        [
                                            usage.component,
                                            usage.platform === 'web' ? 'Web' : usage.platform,
                                            usage.parameter,
                                        ]
                                            .filter(Boolean)
                                            .join(' · '),
                                    )
                                    .join('; ')}
                            </small>
                        </div>
                    ))}
                    <p className="st-note">Смещение задаётся в компоненте.</p>
                </section>
            )}
        </>
    );
};

const ShadowBody = ({
    token,
    saved,
    editable,
    save,
    platform,
    allPlatforms,
    onChange,
    colorLabel,
    picker,
    onOpenPicker,
}: {
    token: ShadowToken;
    saved: ShadowToken;
    editable: boolean;
    save: SaveStatus;
    platform: Exclude<TokenPlatform, 'all'>;
    onChange: InspectorProps['onChange'];
    allPlatforms?: boolean;
} & Pick<InspectorProps, 'colorLabel' | 'picker' | 'onOpenPicker'>) => {
    /** Свойства выбора цвета для слоёв набора [scope]. */
    const colorProps = (scope: LayerScope) => ({
        colorLabel,
        pickerOpen: (index: number) => picker?.scope === scope && picker.index === index,
        onOpenPicker: (index: number) => onOpenPicker(scope, index),
    });
    const [elevationIssue, setElevationIssue] = useState<string | null>(null);
    const serverError = serverErrorOf(save);
    // Слои платформы предпросмотра: свои слои iOS или Android или слои Web, из которых платформа строится.
    const layersOf = (selected: NativePlatform) =>
        token.platforms[selected]?.layers ?? token.native[selected]?.layers ?? token.layers;
    const comparison = allPlatforms ? [token.layers, ...PLATFORM_ORDER.map(layersOf)] : undefined;
    const shownLayers = comparison
        ? Array.from(
              { length: Math.max(...comparison.map((layers) => layers.length)) },
              (_, index) => comparison.find((layers) => layers[index])![index],
          )
        : undefined;
    const setShadow = (change: (value: Extract<SizeTokenValue, { kind: 'shadow' }>) => SizeTokenValue) =>
        onChange((value) => (value.kind === 'shadow' ? change(value) : value));
    const setPlatformLayers = (platform: NativePlatform, layers: ShadowLayer[]) =>
        setShadow((value) => {
            const platforms = { ...value.platforms };
            platforms[platform] = layers;
            return { ...value, platforms };
        });
    const elevationMessage = elevationIssue ?? serverError('fallbackElevation');
    return (
        <>
            <section className="st-section tw-section">
                <SectionHeader title="Слои" />
                <ShadowLayers
                    layers={shownLayers ?? (platform === 'web' ? token.layers : layersOf(platform))}
                    comparisonLayers={comparison}
                    editable={editable}
                    scope={allPlatforms ? 'Все платформы' : platform === 'web' ? 'Web' : PLATFORM_LABELS[platform]}
                    fieldPrefix={platform === 'web' ? 'layers' : `platforms.${platform}.layers`}
                    serverError={serverError}
                    {...colorProps(platform)}
                    onChange={(layers, change) =>
                        allPlatforms && change
                            ? onChange((value) => withAllPlatformLayers(value, token, change))
                            : platform !== 'web'
                              ? setPlatformLayers(platform, layers)
                              : setShadow((value) => ({ ...value, layers }))
                    }
                />
            </section>
            {(allPlatforms || platform === 'android') && (
                <section className="st-section tw-section">
                    <SectionHeader title="Android" />
                    <label className="st-override tw-field-inline">
                        <span className="tw-field-label">Elevation</span>
                        <CommitInput
                            className={`st-input ${fieldClass(elevationMessage ? 'error' : null)}`}
                            aria-label="Запасная высота Android"
                            value={String(token.fallbackElevation)}
                            disabled={!editable}
                            validate={(raw) => validatePx(raw, RANGES.elevation)}
                            onIssue={setElevationIssue}
                            onCommit={(raw) => setShadow((value) => ({ ...value, fallbackElevation: parsePx(raw) }))}
                        />
                    </label>
                    {elevationMessage && <FieldMessage>{elevationMessage}</FieldMessage>}
                    <p className="st-note">Запасная высота тени для Android.</p>
                </section>
            )}
        </>
    );
};

/** Инспектор радиуса, отступа или тени: шапка `Inspector/Header`, секции `Panel/SectionHeader`, поля `ValueField`. */
export const SizeTokenInspector = (props: InspectorProps) => {
    const { token, saved, editable, canDelete, save } = props;
    const platformPanelId = useId();
    const unmatched = save.state === 'error' && save.error && !knownField(token, save.error.field) ? save.error : null;
    const enabledToggle = useTokenEnabled({
        subject: token.tokenId,
        enabled: props.enabled,
        editable,
        components: saved.components.map((usage) => usage.name),
        save: props.onToggleEnabled,
    });
    return (
        <>
            <InspectorHeader
                title={token.name}
                description={props.description}
                onDescribe={props.onDescribe}
                onRename={props.onRename}
                onReset={props.onReset}
                resetDisabled={props.resetDisabled}
                actions={
                    <>
                        <TokenEnabledButton toggle={enabledToggle} />
                        {canDelete && (
                            <button
                                type="button"
                                className="tw-icon-button"
                                title="Удалить токен"
                                aria-label="Удалить токен"
                                onClick={props.onDelete}
                            >
                                <TrashOutline />
                            </button>
                        )}
                    </>
                }
            />
            {props.onSelectPlatform && (
                <TokenPlatformTabs
                    platform={props.editingPlatform ?? props.platform}
                    onSelect={props.onSelectPlatform}
                    panelId={platformPanelId}
                />
            )}
            <TokenEnabledNotice toggle={enabledToggle} name={token.name} />
            <div
                className="st-inspector-body"
                {...platformPanelAttributes(
                    platformPanelId,
                    props.editingPlatform ?? props.platform,
                    Boolean(props.onSelectPlatform),
                )}
            >
                {!props.published && <SaveLine save={save} otherError={props.otherError} onRetry={props.onRetry} />}
                {unmatched && (
                    <div className="st-warning is-error" role="alert">
                        Не сохранено: {unmatched.message}
                    </div>
                )}
                {token.kind === 'shadow' && saved.kind === 'shadow' ? (
                    <ShadowBody
                        token={token}
                        saved={saved}
                        editable={editable}
                        save={save}
                        platform={props.platform}
                        allPlatforms={props.allPlatforms}
                        onChange={props.onChange}
                        colorLabel={props.colorLabel}
                        picker={props.picker}
                        onOpenPicker={props.onOpenPicker}
                    />
                ) : token.kind !== 'shadow' && saved.kind !== 'shadow' ? (
                    <DimensionBody
                        token={token}
                        saved={saved}
                        editable={editable}
                        save={save}
                        platform={props.platform}
                        allPlatforms={props.allPlatforms}
                        onChange={props.onChange}
                    />
                ) : null}
                {props.otherThemes}
                <Impact token={token} onOpenComponent={props.onOpenComponent} />
            </div>
        </>
    );
};
