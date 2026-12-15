import {
    UnavailableAssignment,
    useInspectorCompatibility,
} from '../../../../features/coreCompatibility/InspectorCompatibility';
import { issueMatchesSource } from '../../../../features/coreCompatibility/model';
import type { CoreIssue } from '../../../../api/coreCompatibilityRepository';
import { useMemo, useState } from 'react';

import type { ComponentAPI, Config } from '../../../../controllers';
import { TyGlyph } from '../../../../components/TyGlyph';

import { InspectorGroup } from './InspectorGroup';
import { InspectorPropertyRow, type InspectorTokenLists } from './InspectorPropertyRow';
import {
    editSource,
    INSPECTOR_SECTIONS,
    SECTION_TITLES,
    collectProperties,
    compareProperties,
    sourceKey,
    type InspectorProperty,
    type Selection,
} from './inspectorModel';

interface InspectorSectionsProps {
    config: Config;
    api: ComponentAPI[];
    selection: Selection;
    tokens: InspectorTokenLists;
    /** Меняется после каждой правки модели: по нему пересобираются строки. */
    updated: object;
    onConfigUpdate: () => void;
    /** Привязка свойства к вариации стиля перед первым значением. */
    onLinkProperty?: (propertyId: string, variationId: string) => Promise<void>;
    /** Запись значения пересечения: источник правки — пересечение, когда в «Variants» выбрано два стиля и больше. */
    onCombinationChange?: (propertyId: string, value: string | null, states?: string[], alpha?: number) => void;
    /** Только просмотр: поля значений неактивны, заголовки, фильтр и сворачивание секций работают. */
    readOnly?: boolean;
}

interface FilterButtonProps {
    title: string;
    on: boolean;
    onToggle: () => void;
}

/** Фильтр группы прототипа: оставляет только заполненные свойства. */
const FilterButton = ({ title, on, onToggle }: FilterButtonProps) => (
    <button
        type="button"
        className={`component-property-filter-button ${on ? 'is-on' : ''}`}
        aria-pressed={on}
        title={on ? 'Показывать все свойства' : 'Показывать только заполненные свойства'}
        aria-label={`Фильтр ${title}`}
        onClick={onToggle}
    >
        <TyGlyph name="filter" />
    </button>
);

/**
 * Свойства источника правки по секциям прототипа (Size … Effects) и группа Behaviour для свойств без секции. Набор
 * строк одинаковый для любого источника; незаданные свойства — пустые строки, фильтр группы оставляет заполненные.
 */
export const InspectorSections = (props: InspectorSectionsProps) => {
    const { config, api, selection, tokens, updated, onConfigUpdate, onLinkProperty } = props;
    // Фильтр «только заполненные» по группам.
    const [filters, setFilters] = useState<Record<string, boolean>>({});
    const properties = useMemo(
        () => collectProperties(config, selection, api).sort(compareProperties),
        [config, api, selection, updated],
    );

    const compatibility = useInspectorCompatibility();
    const relevant =
        compatibility?.issues.filter(
            (issue) => issue.severity === 'blocking' && issueMatchesSource(issue, editSource(config, selection)),
        ) ?? [];
    const missing = relevant.filter(
        (issue) =>
            !properties.some(
                (row) => row.prop.getID() === issue.location.propertyId && issueMatchesSource(issue, row.source),
            ),
    );
    const missingByValue = new Map<string, CoreIssue[]>();
    for (const issue of missing) {
        const key = issue.location.valueId ?? issue.issueId;
        missingByValue.set(key, [...(missingByValue.get(key) ?? []), issue]);
    }
    const row = ({
        prop,
        source,
        isSet,
        linked,
        inheritedFrom,
        inheritedStateSources,
        appliedValue,
        previewWarning,
    }: InspectorProperty) => (
        <InspectorPropertyRow
            key={`${sourceKey(source)}:${prop.getID()}`}
            config={config}
            api={api}
            prop={prop}
            source={source}
            readOnly={props.readOnly}
            isSet={isSet}
            linked={linked}
            inheritedFrom={inheritedFrom}
            inheritedStateSources={inheritedStateSources}
            appliedValue={appliedValue}
            previewWarning={previewWarning}
            onLinkProperty={onLinkProperty}
            tokens={tokens}
            onConfigUpdate={onConfigUpdate}
            onCombinationChange={props.onCombinationChange}
        />
    );

    const group = (title: string, rows: InspectorProperty[], additional = false) => {
        if (!rows.length) return null;
        // По умолчанию секция показывает только заполненные свойства; пустые открываются кнопкой фильтра.
        const filtered = filters[title] ?? true;
        // Унаследованное пересечением значение — тоже значение: фильтр скрывает только строки без значения.
        const visible = filtered ? rows.filter((item) => item.isSet || item.inheritedFrom) : rows;
        return (
            <InspectorGroup
                key={title}
                title={title}
                forceOpen={rows.some((row) =>
                    relevant.some(
                        (issue) =>
                            issue.issueId === compatibility?.focused &&
                            issue.location.propertyId === row.prop.getID() &&
                            issueMatchesSource(issue, row.source),
                    ),
                )}
                additional={additional}
                actions={
                    <FilterButton
                        title={title}
                        on={filtered}
                        onToggle={() => setFilters((current) => ({ ...current, [title]: !filtered }))}
                    />
                }
            >
                {props.readOnly ? (
                    // Отключённые поля остаются в дереве доступности: скринридер читает значения, правка недоступна.
                    <fieldset className="component-inspector-readonly-rows" disabled>
                        {visible.map(row)}
                    </fieldset>
                ) : (
                    visible.map(row)
                )}
            </InspectorGroup>
        );
    };

    return (
        <>
            {missingByValue.size > 0 && (
                <InspectorGroup title="Недоступные назначения">
                    {[...missingByValue].map(([key, issues]) => (
                        <UnavailableAssignment key={key} issues={issues} />
                    ))}
                </InspectorGroup>
            )}
            {INSPECTOR_SECTIONS.map((section) =>
                group(
                    SECTION_TITLES[section],
                    properties.filter((item) => item.section === section),
                ),
            )}
            {/* Как в прототипе: «Поведение» есть, только если в нём есть свойства без основной секции. */}
            {group(
                SECTION_TITLES.Additional,
                properties.filter((item) => item.section === 'Additional'),
                true,
            )}
        </>
    );
};
