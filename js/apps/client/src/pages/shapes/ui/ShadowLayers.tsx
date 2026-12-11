import { useState } from 'react';
import { TrashOutline } from '@salutejs/sdds-icons/16';

import { FieldMessage, fieldClass } from '../../../components/tokenWorkspace';

import {
    DEFAULT_SHADOW_LAYER,
    LAYER_RANGES,
    layerOpacity,
    layerWithHex,
    layerWithOpacity,
    MAX_SHADOW_LAYERS,
    parseHex,
    parseOpacity,
    parsePx,
    SIZE_MESSAGES,
    validatePx,
    type LayerNumberKey,
    type ShadowLayer,
} from '../../../modules/sizeTokens';
import { alphaSwatchStyle } from '../../colors/ui/swatch';
import { CommitInput } from './fields';
import { TyGlyph } from '../../../components/TyGlyph';

const NUMBER_FIELDS: Array<[LayerNumberKey, string]> = [
    ['offsetX', 'X'],
    ['offsetY', 'Y'],
    ['blur', 'Blur'],
    ['spread', 'Spread'],
];

interface ShadowLayersProps {
    layers: ShadowLayer[];
    comparisonLayers?: readonly (readonly ShadowLayer[])[];
    editable: boolean;
    /** Подпись набора для полей: «Веб», «iOS». */
    scope: string;
    /** Путь поля ошибки сервера: `layers`, `platforms.ios.layers`. */
    fieldPrefix: string;
    /** Ошибка сервера поля с путём, начинающимся с [prefix]. */
    serverError: (prefix: string) => string | null;
    /** Название ступени палитры цвета слоя («Gray 900») или `null` у HEX. */
    colorLabel: (layer: ShadowLayer) => string | null;
    /** Открыт ли выбор цвета слоя [index]. */
    pickerOpen: (index: number) => boolean;
    onOpenPicker: (index: number) => void;
    onChange: (layers: ShadowLayer[], change?: (layers: ShadowLayer[]) => ShadowLayer[]) => void;
}

/** Слои тени: X, Y, Blur, Spread, цвет (HEX или ступень палитры) и прозрачность; добавление и удаление слоя. */
export const ShadowLayers = ({
    layers,
    comparisonLayers,
    editable,
    scope,
    fieldPrefix,
    serverError,
    colorLabel,
    pickerOpen,
    onOpenPicker,
    onChange,
}: ShadowLayersProps) => {
    const [errors, setErrors] = useState<Record<string, string | null>>({});
    const setError = (key: string, message: string | null) => setErrors((current) => ({ ...current, [key]: message }));
    const edit = (change: (layers: ShadowLayer[]) => ShadowLayer[]) => onChange(change(layers), change);
    const updateLayer = (index: number, change: (layer: ShadowLayer) => ShadowLayer) =>
        edit((current) => {
            const next = [...current];
            while (next.length <= index) next.push({ ...(layers[next.length] ?? DEFAULT_SHADOW_LAYER) });
            next[index] = change(next[index]);
            return next;
        });
    const change = (index: number, patch: Partial<ShadowLayer>) =>
        updateLayer(index, (layer) => ({ ...layer, ...patch }));
    const mixed = (index: number, value: (layer: ShadowLayer) => unknown) =>
        Boolean(
            comparisonLayers?.some((platform) => !platform[index] || value(platform[index]) !== value(layers[index])),
        );

    return (
        <>
            {layers.map((layer, index) => {
                const messages = [
                    ...Object.entries(errors)
                        .filter(([key, message]) => key.startsWith(`${index}.`) && message)
                        .map(([, message]) => message as string),
                    serverError(`${fieldPrefix}[${index}]`),
                ].filter(Boolean);
                return (
                    <div key={index} className="st-shadow-layer" data-testid={`${fieldPrefix}-${index}`}>
                        <div className="st-shadow-layer-head">
                            <span>Слой {index + 1}</span>
                            {editable && layers.length > 1 && (
                                <button
                                    type="button"
                                    className="tw-icon-button"
                                    disabled={comparisonLayers?.some(
                                        (platform) => platform.length === 1 && index === 0,
                                    )}
                                    title={
                                        comparisonLayers?.some((platform) => platform.length === 1 && index === 0)
                                            ? 'Нельзя удалить последний слой платформы'
                                            : `Удалить слой ${index + 1}`
                                    }
                                    aria-label={`Удалить слой ${index + 1}`}
                                    onClick={() => {
                                        setErrors({});
                                        edit((current) => current.filter((_, position) => position !== index));
                                    }}
                                >
                                    <TrashOutline />
                                </button>
                            )}
                        </div>
                        <div className="st-shadow-fields">
                            {NUMBER_FIELDS.map(([key, label]) => (
                                <label key={key} className="st-layer-field">
                                    <span className="tw-field-label">{label}</span>
                                    <CommitInput
                                        className={`st-input ${fieldClass(errors[`${index}.${key}`] ? 'error' : null)}`}
                                        aria-label={`${scope}, слой ${index + 1}, ${label}`}
                                        value={String(layer[key])}
                                        mixed={mixed(index, (layer) => layer[key])}
                                        disabled={!editable}
                                        validate={(raw) => {
                                            const message = validatePx(raw, LAYER_RANGES[key]);
                                            return message && `${label}: ${message}`;
                                        }}
                                        onIssue={(message) => setError(`${index}.${key}`, message)}
                                        onCommit={(raw) => change(index, { [key]: parsePx(raw) })}
                                    />
                                </label>
                            ))}
                        </div>
                        {/* Поле цвета по `colorInspectorField` прототипа: свотч внутри поля открывает выбор цвета,
                            HEX или название ступени палитры, прозрачность справа. */}
                        <div className="st-color">
                            <span className="tw-field-label">Цвет</span>
                            <div
                                className={`figma-value-control ${fieldClass(
                                    errors[`${index}.hex`] || errors[`${index}.opacity`] ? 'error' : null,
                                )}`}
                            >
                                <div className="figma-value-main">
                                    <button
                                        type="button"
                                        className={`swatch-button alpha-swatch ${pickerOpen(index) ? 'is-open' : ''}`}
                                        style={
                                            mixed(index, (item) => item.colorRef ?? item.color.toUpperCase())
                                                ? undefined
                                                : alphaSwatchStyle(layer.color)
                                        }
                                        aria-label={`${scope}, слой ${index + 1}, выбор цвета`}
                                        aria-expanded={pickerOpen(index)}
                                        disabled={!editable}
                                        onClick={() => onOpenPicker(index)}
                                    >
                                        {mixed(index, (item) => item.colorRef ?? item.color.toUpperCase()) && (
                                            <TyGlyph name="layers" />
                                        )}
                                    </button>
                                    <CommitInput
                                        aria-label={`${scope}, слой ${index + 1}, HEX`}
                                        value={colorLabel(layer) ?? layer.color.slice(1, 7).toUpperCase()}
                                        mixed={mixed(
                                            index,
                                            (item) => item.colorRef ?? item.color.slice(0, 7).toUpperCase(),
                                        )}
                                        disabled={!editable}
                                        validate={(raw) => (parseHex(raw) ? null : SIZE_MESSAGES.hex)}
                                        onIssue={(message) => setError(`${index}.hex`, message)}
                                        // Введённый HEX заменяет ссылку на ступень палитры.
                                        onCommit={(raw) =>
                                            updateLayer(index, (item) => layerWithHex(item, parseHex(raw)!))
                                        }
                                    />
                                </div>
                                <div className="figma-value-alpha">
                                    <CommitInput
                                        aria-label={`${scope}, слой ${index + 1}, прозрачность`}
                                        value={String(layerOpacity(layer))}
                                        mixed={mixed(index, layerOpacity)}
                                        disabled={!editable}
                                        validate={(raw) => (parseOpacity(raw) === null ? SIZE_MESSAGES.opacity : null)}
                                        onIssue={(message) => setError(`${index}.opacity`, message)}
                                        onCommit={(raw) =>
                                            updateLayer(index, (item) => layerWithOpacity(item, parseOpacity(raw)!))
                                        }
                                    />
                                    <i>%</i>
                                </div>
                            </div>
                        </div>
                        {messages.map((message) => (
                            <FieldMessage key={message}>{message}</FieldMessage>
                        ))}
                    </div>
                );
            })}
            {editable && (
                <button
                    type="button"
                    className="st-link-button"
                    disabled={layers.length >= MAX_SHADOW_LAYERS}
                    onClick={() =>
                        edit((current) => [...current, { ...DEFAULT_SHADOW_LAYER }].slice(0, MAX_SHADOW_LAYERS))
                    }
                >
                    + Добавить слой
                </button>
            )}
        </>
    );
};
