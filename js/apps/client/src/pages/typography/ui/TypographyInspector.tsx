import {
    useId,
    useCallback,
    useEffect,
    useRef,
    useState,
    type CSSProperties,
    type KeyboardEvent,
    type ReactNode,
    type RefObject,
} from 'react';
import { ChevronDownOutline, TrashOutline } from '@salutejs/sdds-icons/16';

import {
    FieldMessage,
    InspectorHeader,
    TokenPlatformTabs,
    platformPanelAttributes,
    MIXED_PLATFORM_VALUE,
    mixedValueHint,
    instancesLabel,
    SectionHeader,
    TokenEnabledButton,
    TokenEnabledNotice,
    fieldClass,
    useTokenEnabled,
    type TokenPlatform,
} from '../../../components/tokenWorkspace';
import {
    TYPOGRAPHY_OVERRIDE_PLATFORMS,
    TYPOGRAPHY_VARIANTS,
    TYPOGRAPHY_WEIGHTS,
    formatNumber,
    groupLabel,
    lineHeightWarning,
    parseNumber,
    screenLabel,
    styleLabel,
    styleTokenName,
    styleVariant,
    styleForPlatform,
    variantSize,
    type TypographyField,
    type TypographyOverridePlatform,
    type TypographyFamily,
    type TypographyStyle,
    type TypographyStyleChange,
    type TypographyVariant,
} from '../../../modules/typographyTokens';
import type { TypographyFieldError } from '../useTypographyEditor';

interface TypographyInspectorProps {
    style: TypographyStyle;
    /** Блок «В других темах» под разделом «Стиль». */
    otherThemes?: ReactNode;
    families: TypographyFamily[];
    themeCount: number;
    editable: boolean;
    banners: ReactNode;
    /** Выбранное начертание: общее с бордом, остаётся при выборе другого стиля. */
    variant: TypographyVariant;
    description: string;
    /** Подсказка пустого описания — образец текста группы. */
    descriptionPlaceholder?: string;
    onDescribe?: (description: string) => Promise<void>;
    /** Признак `enabled` стиля и его смена для всех начертаний на всех экранах. */
    enabled: boolean;
    onToggleEnabled: (enabled: boolean) => Promise<void>;
    /** Переименование двойным щелчком по имени: правится размер стиля, группа не меняется. */
    onRename?: (size: string) => Promise<void>;
    /** Удаление стиля на всех экранах; без него кнопки нет. */
    onDelete?: () => void;
    /** Сброс изменений стиля в черновике: кнопку подключает экран, когда действие задано. */
    onReset?: () => void;
    resetDisabled?: boolean;
    error: (field: TypographyField, platform?: 'web' | TypographyOverridePlatform) => TypographyFieldError | null;
    onChange: (change: TypographyStyleChange) => void;
    onOpenComponent: (name: string) => void;
    /** Платформа предпросмотра: поля показывают и правят значения этой платформы. */
    platform: Exclude<TokenPlatform, 'all'>;
    /** Общая правка трёх платформ. */
    allPlatforms?: boolean;
    editingPlatform?: TokenPlatform;
    onSelectPlatform?: (platform: TokenPlatform) => void;
}

/** Значки полей `Inspector/TypographyPropertyIcon`: буквы «Tt», «B», «Aa» и знаки размеров из прототипа. */
const ICONS = {
    family: <span className="typography-property-letters">Tt</span>,
    weight: <span className="typography-property-letters">B</span>,
    variant: <span className="typography-property-letters">Aa</span>,
    size: (
        <svg viewBox="0 0 16 16" aria-hidden="true">
            <path d="M3 3.5h10M8 3.5v9M5.5 12.5h5" />
        </svg>
    ),
    lineHeight: (
        <svg viewBox="0 0 16 16" aria-hidden="true">
            <path d="M5 3.5h8M5 8h6M5 12.5h8M2.5 3v10M1 4.5 2.5 3 4 4.5M1 11.5 2.5 13 4 11.5" />
        </svg>
    ),
    letterSpacing: (
        <svg viewBox="0 0 16 16" aria-hidden="true">
            <path d="m1.5 12 2-2m-2 2 2 2M14.5 12l-2-2m2 2-2 2" />
            <path d="m5 10 2-6h2l2 6M6 8h4" />
        </svg>
    ),
} as const;

type IconName = keyof typeof ICONS;

const PropertyIcon = ({ name }: { name: IconName }) => <span className="typography-property-icon">{ICONS[name]}</span>;

const familyTitle = (name: string) => name.charAt(0).toUpperCase() + name.slice(1);

/** Закрывает открытое меню по Escape и по нажатию мыши вне `ref`. */
const useDismiss = (ref: RefObject<HTMLElement>, open: boolean, close: () => void) => {
    useEffect(() => {
        if (!open) return;
        const dismiss = (event: Event) => {
            if (
                event instanceof globalThis.KeyboardEvent
                    ? event.key === 'Escape'
                    : !ref.current?.contains(event.target as Node)
            )
                close();
        };
        document.addEventListener('mousedown', dismiss);
        document.addEventListener('keydown', dismiss);
        return () => {
            document.removeEventListener('mousedown', dismiss);
            document.removeEventListener('keydown', dismiss);
        };
    }, [ref, open, close]);
};

/** Открытый список прокручивается к выбранному пункту. */
const useRevealSelected = (menu: RefObject<HTMLElement>, open: boolean) => {
    useEffect(() => {
        if (!open) return;
        const selected = menu.current?.querySelector<HTMLElement>('[aria-selected="true"]');
        selected?.scrollIntoView?.({ block: 'nearest' });
    }, [menu, open]);
};

type Tone = 'error' | 'warning' | null;

interface FieldShellProps {
    icon: IconName;
    tone: Tone;
    open?: boolean;
    disabled: boolean;
    children: ReactNode;
}

/** Поле значения `Inspector/TypographyField`: значок, значение и действие; рамка показывает фокус и состояние. */
const FieldShell = ({ icon, tone, open, disabled, children }: FieldShellProps) => (
    <div className={`typography-field ${fieldClass(tone)} ${open ? 'is-open' : ''} ${disabled ? 'is-disabled' : ''}`}>
        <PropertyIcon name={icon} />
        {children}
    </div>
);

interface NumberFieldProps extends Omit<FieldShellProps, 'children' | 'open'> {
    label: string;
    value: number;
    mixed?: boolean;
    onCommit: (value: number) => void;
}

/** Числовое поле: правка отправляется при уходе из поля или Enter; не число возвращает прежнее значение. */
const NumberField = ({ label, value, mixed = false, tone, disabled, onCommit, ...shell }: NumberFieldProps) => {
    const initialText = mixed ? '' : formatNumber(value);
    const [text, setText] = useState(initialText);
    useEffect(() => setText(initialText), [value, mixed, initialText]);
    const commit = () => {
        const parsed = parseNumber(text);
        if (parsed === null) {
            setText(initialText);
            return;
        }
        if (mixed || parsed !== value || tone === 'error') onCommit(parsed);
    };
    return (
        <FieldShell {...shell} tone={tone} disabled={disabled}>
            <input
                className="typography-field-input"
                value={text}
                data-platform-mixed={mixed || undefined}
                {...mixedValueHint(mixed)}
                aria-label={label}
                aria-invalid={tone === 'error'}
                disabled={disabled}
                onChange={(event) => setText(event.target.value)}
                onBlur={commit}
                onKeyDown={(event: KeyboardEvent<HTMLInputElement>) => {
                    if (event.key === 'Enter') event.currentTarget.blur();
                }}
            />
        </FieldShell>
    );
};

interface SelectOption {
    value: string;
    label: ReactNode;
}

interface SelectFieldProps extends Omit<FieldShellProps, 'children' | 'open'> {
    label: string;
    /** Доступное имя списка, если оно отличается от имени поля. */
    menuLabel?: string;
    value: string;
    mixed?: boolean;
    /** Значение в поле, если оно отличается от подписи пункта. */
    display?: ReactNode;
    options: SelectOption[];
    onChange: (value: string) => void;
}

/**
 * Поле выбора: значок, значение и шеврон, список — меню `Dropdown/Menu`. Нативный `<select>` браузеры рисуют
 * по-своему, в Chrome на Windows — светлым текстом на белом.
 */
const SelectField = ({
    label,
    menuLabel,
    value,
    mixed = false,
    display,
    options,
    disabled,
    onChange,
    ...shell
}: SelectFieldProps) => {
    const [open, setOpen] = useState(false);
    const ref = useRef<HTMLDivElement>(null);
    const menu = useRef<HTMLDivElement>(null);
    const close = useCallback(() => setOpen(false), []);
    useDismiss(ref, open, close);
    useRevealSelected(menu, open);
    const selected = mixed ? undefined : options.find((option) => option.value === value);
    return (
        <div className="typography-select" ref={ref}>
            <FieldShell {...shell} disabled={disabled} open={open && !disabled}>
                <button
                    type="button"
                    className="typography-select-trigger"
                    data-platform-mixed={mixed || undefined}
                    aria-label={label}
                    aria-haspopup="listbox"
                    aria-expanded={open}
                    title={typeof selected?.label === 'string' ? selected.label : undefined}
                    disabled={disabled}
                    onClick={() => setOpen((current) => !current)}
                >
                    <span className="typography-select-value">
                        {mixed ? MIXED_PLATFORM_VALUE : (display ?? selected?.label ?? value)}
                    </span>
                    {!disabled && <ChevronDownOutline className="typography-select-chevron" />}
                </button>
            </FieldShell>
            {open && !disabled && (
                <div className="tw-menu typography-menu" role="listbox" aria-label={menuLabel ?? label} ref={menu}>
                    {options.map((option) => (
                        <button
                            key={option.value}
                            type="button"
                            role="option"
                            aria-selected={!mixed && option.value === value}
                            className="tw-menu-item"
                            onClick={() => {
                                setOpen(false);
                                if (mixed || option.value !== value) onChange(option.value);
                            }}
                        >
                            {option.label}
                        </button>
                    ))}
                </div>
            )}
        </div>
    );
};

/** Поле стиля, у которого iOS и Android могут задать своё значение. */
type OverridableField = 'size' | 'lineHeight' | 'letterSpacing' | 'weight';

const FIELD_LABELS: Record<OverridableField, string> = {
    size: 'Size',
    lineHeight: 'Line Height',
    letterSpacing: 'Letter Spacing',
    weight: 'Weight',
};

/**
 * Веса прототипа; вес темы вне списка добавляется, чтобы поле показывало текущее значение. Половинное поле веса
 * показывает только число: подпись «400 / Regular» видна в списке и подсказке поля.
 */
const weightOptions = (weight: number | undefined) =>
    (weight === undefined || TYPOGRAPHY_WEIGHTS.some((option) => option.value === weight)
        ? TYPOGRAPHY_WEIGHTS
        : [...TYPOGRAPHY_WEIGHTS, { value: weight, label: String(weight) }].sort((a, b) => a.value - b.value)
    ).map((option) => ({ value: String(option.value), label: option.label }));

/** Сообщения пары полей: ошибки и предупреждение под парой на всю ширину секции. */
interface RowMessage {
    tone: 'error' | 'warning';
    text: string;
}

const RowMessages = ({ messages }: { messages: RowMessage[] }) => {
    const unique = messages.filter(
        (message, index) => messages.findIndex((other) => other.text === message.text) === index,
    );
    return (
        <>
            {unique.map((message) => (
                <FieldMessage key={message.text} tone={message.tone}>
                    {message.text}
                </FieldMessage>
            ))}
        </>
    );
};

/** Инспектор стиля: шапка, секции «Стиль», «Влияние» и список компонентов. */
export const TypographyInspector = (props: TypographyInspectorProps) => {
    const { style, families, themeCount, editable, error, onChange } = props;
    const platformPanelId = useId();
    const disabled = !editable;
    const variant = styleVariant(style, props.variant);
    const variantLabel = TYPOGRAPHY_VARIANTS.find(({ id }) => id === variant)?.label ?? variant;
    const activePlatform = props.allPlatforms ? undefined : props.platform;

    const numericValues = (platform: 'web' | TypographyOverridePlatform) => {
        const values = styleForPlatform(style, platform);
        return {
            size: variantSize(values, variant),
            lineHeight: values.lineHeightPx,
            letterSpacing: values.letterSpacingEm,
            weight: values.variants[variant]?.weight,
        };
    };
    const base = numericValues('web');
    const shown = numericValues(props.platform);
    const isMixed = (field: OverridableField) =>
        Boolean(
            props.allPlatforms &&
            TYPOGRAPHY_OVERRIDE_PLATFORMS.some(({ id }) => {
                const value = base[field];
                return value !== undefined && Math.abs((numericValues(id)[field] ?? value) - value) > 1e-6;
            }),
        );
    const commitValue = (field: OverridableField, value: number) => {
        const change: TypographyStyleChange =
            field === 'weight' ? { weights: { [variant]: value } } : { [field]: value };
        if (props.platform !== 'web') change.platform = props.platform;
        onChange(change);
    };
    const errorKey = (field: OverridableField): TypographyField => (field === 'weight' ? `weights.${variant}` : field);
    const messagesOf = (field: OverridableField): RowMessage[] => {
        const invalid = error(errorKey(field), activePlatform);
        if (invalid) return [{ tone: 'error', text: invalid.message }];
        const values = numericValues(activePlatform ?? 'web');
        const warning = field === 'lineHeight' ? lineHeightWarning(values.size, values.lineHeight) : null;
        return warning ? [{ tone: 'warning', text: warning }] : [];
    };
    const toneOf = (field: OverridableField): Tone => messagesOf(field)[0]?.tone ?? null;
    const valueLine = (content: ReactNode) => (
        <div className="typography-overridable">
            <div className="typography-value-line">{content}</div>
        </div>
    );
    const numberField = (field: Exclude<OverridableField, 'weight'>) =>
        valueLine(
            <NumberField
                key={`${props.platform}:${field}:${style.screen}:${style.group}.${style.size}:${field === 'size' ? variant : ''}`}
                icon={field}
                label={FIELD_LABELS[field]}
                value={error(field, activePlatform)?.rejected?.[field] ?? shown[field]}
                mixed={isMixed(field) && !error(field, activePlatform)?.rejected}
                tone={toneOf(field)}
                disabled={disabled}
                onCommit={(value) => commitValue(field, value)}
            />,
        );

    const shownFontFamily = styleForPlatform(style, activePlatform ?? 'web').fontFamily;
    const mixedFontFamily = Boolean(
        props.allPlatforms &&
        TYPOGRAPHY_OVERRIDE_PLATFORMS.some(({ id }) => styleForPlatform(style, id).fontFamily !== style.fontFamily),
    );
    const family = families.find((item) => item.name === shownFontFamily);
    const familyError = error('fontFamily', activePlatform);
    const shownWeight = shown.weight;
    const instances = style.components.reduce((sum, component) => sum + component.count, 0);
    const enabledToggle = useTokenEnabled({
        subject: `${style.group}.${style.size}.${variant}`,
        enabled: props.enabled,
        editable,
        components: style.components.map((component) => component.name),
        save: props.onToggleEnabled,
    });

    return (
        <>
            <div
                className="typography-inspector-head"
                style={{ '--ty-screen-prefix': `"${screenLabel(style.screen)} экраны · "` } as CSSProperties}
            >
                <InspectorHeader
                    title={`${groupLabel(style.group)} / ${styleLabel(style)} ${variantLabel}`}
                    description={props.description}
                    descriptionPlaceholder={props.descriptionPlaceholder}
                    onDescribe={editable ? props.onDescribe : undefined}
                    onRename={editable ? props.onRename : undefined}
                    renameValue={style.size}
                    onReset={props.onReset}
                    resetDisabled={props.resetDisabled || disabled}
                    actions={
                        <>
                            <TokenEnabledButton toggle={enabledToggle} />
                            {props.onDelete && (
                                <button
                                    type="button"
                                    className="tw-icon-button"
                                    title="Удалить стиль"
                                    aria-label="Удалить стиль"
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
                <TokenEnabledNotice
                    toggle={enabledToggle}
                    name={`${groupLabel(style.group)} / ${styleLabel(style)} ${variantLabel}`}
                />
                {props.banners}
                <section className="typography-section tw-section">
                    <SectionHeader title="Стиль" />
                    <div className="typography-section-body tw-field-stack">
                        <div className="typography-variant-token" title="Токен открытого начертания">
                            {styleTokenName(style, variant)}
                        </div>
                        <div className="typography-field-row">
                            {valueLine(
                                <SelectField
                                    icon="weight"
                                    label={`Weight ${variantLabel}`}
                                    value={String(shownWeight ?? '')}
                                    mixed={isMixed('weight')}
                                    display={shownWeight === undefined ? undefined : String(shownWeight)}
                                    disabled={disabled || shownWeight === undefined}
                                    tone={toneOf('weight')}
                                    options={weightOptions(shownWeight)}
                                    onChange={(value) => commitValue('weight', Number(value))}
                                />,
                            )}
                        </div>
                        <RowMessages messages={messagesOf('weight')} />
                        <p className="typography-shared-note">Общие для Regular, Medium и Bold</p>
                        <SelectField
                            icon="family"
                            label="Семейство шрифта"
                            menuLabel="Семейства"
                            value={shownFontFamily}
                            mixed={mixedFontFamily}
                            display={
                                <>
                                    {familyTitle(shownFontFamily)} <small>{family?.fontName ?? ''}</small>
                                </>
                            }
                            disabled={disabled}
                            tone={familyError ? 'error' : null}
                            options={families.map((item) => ({
                                value: item.name,
                                label: (
                                    <>
                                        {familyTitle(item.name)} <small>{item.fontName}</small>
                                    </>
                                ),
                            }))}
                            onChange={(fontFamily) => onChange({ fontFamily })}
                        />
                        {familyError && <FieldMessage>{familyError.message}</FieldMessage>}
                        <div className="typography-field-row">{numberField('size')}</div>
                        <RowMessages messages={messagesOf('size')} />
                        <div className="typography-field-row">
                            {numberField('lineHeight')}
                            {numberField('letterSpacing')}
                        </div>
                        <RowMessages messages={[...messagesOf('lineHeight'), ...messagesOf('letterSpacing')]} />
                    </div>
                </section>
                {props.otherThemes}
                <section className="typography-section tw-section">
                    <SectionHeader title="Влияние" />
                    <div className="typography-impact-row tw-list-row">
                        Темы <b>{themeCount}</b>
                    </div>
                    <div className="typography-impact-row tw-list-row">
                        Компоненты <b>{style.components.length}</b>
                    </div>
                </section>
                {style.components.length > 0 && (
                    <section className="typography-section tw-section">
                        <SectionHeader title={`Список компонентов · ${instancesLabel(instances)}`} />
                        {style.components.map((component) => (
                            <button
                                key={component.name}
                                type="button"
                                className="typography-impact-row tw-list-row is-link"
                                title={`Открыть компонент ${component.name}`}
                                onClick={() => props.onOpenComponent(component.name)}
                            >
                                {component.name} <b>{component.count}</b>
                            </button>
                        ))}
                    </section>
                )}
            </div>
        </>
    );
};
