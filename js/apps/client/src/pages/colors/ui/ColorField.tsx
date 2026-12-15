import { useEffect, useState, type ReactNode } from 'react';

import { FieldMessage, fieldClass, mixedValueHint } from '../../../components/tokenWorkspace';
import { fieldText, type ColorFieldValue } from '../../../modules/colorTokens';
import { alphaSwatchStyle } from './swatch';
import { TyGlyph } from '../../../components/TyGlyph';

interface ColorFieldProps {
    /** Подпись в колонке подписей: «Light» или строка платформы «↳ iOS». */
    label: string;
    /** Доступное имя поля; по умолчанию — подпись. */
    name?: string;
    value: ColorFieldValue;
    mixed?: boolean;
    mixedOpacity?: boolean;
    hideOpacity?: boolean;
    editable: boolean;
    pickerOpen: boolean;
    invalid: boolean;
    /** Сообщение об ошибке значения под полем. */
    message?: string | null;
    /** Получает кнопку цвета, пока у поля открыт выбор цвета: к ней привязывается окно выбора. */
    pickerAnchor?: (node: HTMLButtonElement | null) => void;
    onOpenPicker: () => void;
    onCommit: (value: string) => void;
    onOpacity: (percent: number) => void;
    /** Кнопка справа от значения: «+» платформ или «×» строки платформы. */
    trailing?: ReactNode;
}

/** HEX из ввода с сохранением текущей альфы, если не введены 8 цифр (`colorWithRgbPreservingAlpha`). */
const withAlpha = (input: string, current: ColorFieldValue) => {
    let rgb = input.trim().replace(/^#/, '');
    if (/^[0-9a-f]{3}$/i.test(rgb)) rgb = [...rgb].map((c) => c + c).join('');
    if (/^[0-9a-f]{8}$/i.test(rgb)) return `#${rgb.toUpperCase()}`;
    if (!/^[0-9a-f]{6}$/i.test(rgb)) return input.trim();
    const alpha =
        current.opacity < 1
            ? Math.round(current.opacity * 255)
                  .toString(16)
                  .padStart(2, '0')
            : '';
    return `#${rgb}${alpha}`.toUpperCase();
};

/** Поле значения инспектора по `colorInspectorField` прототипа. */
export const ColorField = ({
    label,
    name = label,
    value,
    mixed = false,
    mixedOpacity = false,
    hideOpacity = false,
    editable,
    pickerOpen,
    invalid,
    message = null,
    pickerAnchor,
    onOpenPicker,
    onCommit,
    onOpacity,
    trailing,
}: ColorFieldProps) => {
    const gradient = value.kind === 'gradient';
    const linked = Boolean(value.paletteLabel) || gradient;
    const text = mixed ? '' : fieldText(value);
    const percent = Math.round(value.opacity * 100);
    const [draft, setDraft] = useState(text);
    const initialAlpha = mixedOpacity ? '' : String(percent);
    const [alpha, setAlpha] = useState(initialAlpha);
    useEffect(() => setDraft(text), [text]);
    useEffect(() => setAlpha(initialAlpha), [percent, mixedOpacity, initialAlpha]);
    const showAlpha = !hideOpacity && !gradient && (!value.paletteLabel || percent < 100 || mixedOpacity);

    const commitText = () => {
        if (!draft.trim() || draft === text) return;
        onCommit(withAlpha(draft, mixed ? { ...value, opacity: 1 } : value));
    };
    const commitAlpha = () => {
        const numeric = Number.parseFloat(alpha.replace('%', ''));
        if (!Number.isFinite(numeric) || (!mixedOpacity && Math.round(numeric) === percent))
            return setAlpha(initialAlpha);
        onOpacity(numeric);
    };

    return (
        <div className="figma-inspector-field tw-field-inline">
            <span className="figma-inspector-field-label tw-field-label">{label}</span>
            <div className="ct-value-line tw-field-line">
                <div className={`figma-value-control ${fieldClass(invalid || message ? 'error' : null)}`}>
                    <div className="figma-value-main">
                        <button
                            ref={pickerOpen ? pickerAnchor : undefined}
                            type="button"
                            className={`swatch-button alpha-swatch ${pickerOpen ? 'is-open' : ''}`}
                            aria-label={`Выбор цвета: ${name}`}
                            aria-expanded={pickerOpen}
                            style={mixed ? undefined : alphaSwatchStyle(value.resolved)}
                            disabled={!editable}
                            onClick={onOpenPicker}
                        >
                            {mixed && <TyGlyph name="layers" />}
                        </button>
                        {(linked && !mixed) || !editable ? (
                            <input
                                readOnly
                                aria-label={name}
                                aria-invalid={invalid}
                                value={text}
                                {...mixedValueHint(mixed)}
                                onClick={editable ? onOpenPicker : undefined}
                                disabled={!editable}
                            />
                        ) : (
                            <input
                                aria-label={name}
                                aria-invalid={invalid}
                                value={draft}
                                {...mixedValueHint(mixed)}
                                onChange={(event) => setDraft(event.target.value)}
                                onBlur={commitText}
                                onKeyDown={(event) => event.key === 'Enter' && commitText()}
                            />
                        )}
                    </div>
                    {showAlpha && (
                        <div className="figma-value-alpha">
                            <input
                                aria-label={`${name}, прозрачность в процентах`}
                                value={alpha}
                                {...mixedValueHint(mixedOpacity, '—')}
                                readOnly={!editable}
                                disabled={!editable}
                                onChange={(event) => setAlpha(event.target.value)}
                                onBlur={commitAlpha}
                                onKeyDown={(event) => event.key === 'Enter' && commitAlpha()}
                            />
                            <i>%</i>
                        </div>
                    )}
                </div>
                {trailing}
            </div>
            {message && <FieldMessage>{message}</FieldMessage>}
        </div>
    );
};
