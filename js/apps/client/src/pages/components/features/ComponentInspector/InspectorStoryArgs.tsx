import { useState, type KeyboardEvent } from 'react';

import type { PreviewExamplePropertyDescription } from '../../../../composePreview';
import type { StoryArgs, StoryArgValue } from '../ComponentEditorPreview/storyArgs';

import { humanizeName } from './inspectorModel';

interface StoryArgRowProps {
    property: PreviewExamplePropertyDescription;
    value: StoryArgValue;
    onChange: (name: string, value: StoryArgValue) => void;
}

/** Число из ввода: `int` — только целое; пустой и промежуточный ввод (`-`, `0.`) не применяется. */
const parseArgNumber = (raw: string, type: 'int' | 'float') => {
    const text = raw.trim();
    if (!text) return undefined;
    const number = type === 'int' ? Number.parseInt(text, 10) : Number(text);
    return Number.isFinite(number) ? number : undefined;
};

/** Поле числового аргумента: текст ввода живёт черновиком, пока он не разбирается как число. */
const NumberArg = ({ property, value, onChange }: StoryArgRowProps & { property: { type: 'int' | 'float' } }) => {
    const [draft, setDraft] = useState<string>();
    const label = humanizeName(property.name);
    return (
        <input
            type="text"
            inputMode="decimal"
            className="component-story-arg-input"
            aria-label={label}
            value={draft ?? String(value)}
            onChange={(event) => {
                setDraft(event.target.value);
                const number = parseArgNumber(event.target.value, property.type);
                if (number !== undefined) onChange(property.name, number);
            }}
            onBlur={() => setDraft(undefined)}
            onKeyDown={blurOnEnter}
        />
    );
};

/** `Enter` снимает фокус: значение уже применено к превью, уход из поля показывает, что ввод закончен. */
const blurOnEnter = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key === 'Enter') event.currentTarget.blur();
};

/** Строка аргумента story (`component-instance-preview-row` прототипа) в разметке строк вариаций. */
const StoryArgRow = (props: StoryArgRowProps) => {
    const { property, value, onChange } = props;
    const label = humanizeName(property.name);

    if (property.type === 'boolean') {
        return (
            <label className="component-variation-picker component-instance-preview-row" title={property.name}>
                <span>{label}</span>
                <span className="component-variation-flag">
                    <input
                        type="checkbox"
                        role="switch"
                        className="inspector-switch"
                        aria-label={label}
                        checked={Boolean(value)}
                        onChange={(event) => onChange(property.name, event.target.checked)}
                    />
                </span>
            </label>
        );
    }

    const control =
        property.type === 'singleChoice' ? (
            <select
                aria-label={label}
                value={String(value)}
                onChange={(event) => onChange(property.name, event.target.value)}
            >
                {property.variants.map((variant) => (
                    <option key={variant} value={variant}>
                        {variant === '' ? '—' : variant}
                    </option>
                ))}
            </select>
        ) : property.type === 'string' ? (
            <input
                type="text"
                className="component-story-arg-input"
                aria-label={label}
                value={String(value)}
                onChange={(event) => onChange(property.name, event.target.value)}
                onKeyDown={blurOnEnter}
            />
        ) : (
            <NumberArg {...props} property={property} />
        );

    return (
        <label className="component-variation-picker component-instance-preview-row" title={property.name}>
            <span>{label}</span>
            <span className="component-variation-picker-value">{control}</span>
        </label>
    );
};

/** Выбор story плагина первой строкой секции: вне списка аргументов, потому что сам аргументом не является. */
const StoryChoiceRow = ({ stories }: { stories: NonNullable<StoryArgs['stories']> }) => (
    <label className="component-variation-picker component-instance-preview-row">
        <span>История</span>
        <span className="component-variation-picker-value">
            <select
                aria-label="История"
                value={stories.selected}
                onChange={(event) => stories.onSelect(event.target.value)}
            >
                {stories.items.map((story) => (
                    <option key={story.id} value={story.id}>
                        {story.name}
                    </option>
                ))}
            </select>
        </span>
    </label>
);

/** Есть что показать в секции Preview: аргументы story или выбор story. */
export const hasStoryControls = (storyArgs?: StoryArgs) =>
    Boolean(storyArgs?.properties.length || (storyArgs?.stories?.items.length ?? 0) > 1);

/**
 * Аргументы story в секции Preview (`component-instance-preview-controls` прототипа): действуют только на превью,
 * в сочетание вариаций и модель компонента не попадают.
 */
export const InspectorStoryArgs = ({ storyArgs }: { storyArgs?: StoryArgs }) =>
    storyArgs && hasStoryControls(storyArgs) ? (
        <>
            {storyArgs.stories && storyArgs.stories.items.length > 1 && <StoryChoiceRow stories={storyArgs.stories} />}
            {storyArgs.properties.length > 0 && (
                <div key={storyArgs.key} className="component-instance-preview-controls" aria-label="Аргументы story">
                    {storyArgs.properties.map((property) => (
                        <StoryArgRow
                            key={property.name}
                            property={property}
                            value={storyArgs.values[property.name] ?? property.defaultValue}
                            onChange={storyArgs.onChange}
                        />
                    ))}
                </div>
            )}
        </>
    ) : null;
