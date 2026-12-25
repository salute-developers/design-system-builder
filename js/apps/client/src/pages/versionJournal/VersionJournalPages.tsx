import { isPublicDsRead } from '../../api/dsReadBoundary';
import { CompatibilityHint } from '../../features/coreCompatibility/PropertyWarningIndicator';
import { compatibilityStatus, validationLabel } from '../../features/coreCompatibility/model';
import { useCoreCompatibility } from '../../hooks/useCoreCompatibility';
import type { DraftRefreshOptions } from '../../api/editorContracts';
import { FormEvent, lazy, Suspense, useEffect, useMemo, useRef, useState, useId } from 'react';
import { useNavigate, useOutletContext, useSearchParams } from 'react-router-dom';
import { ArrowBackOutline } from '@salutejs/sdds-icons/16';

import type { DesignSystem } from '../../controllers';
import type { DesignSystemVersionDto, DraftChangeDto, EditorContextKey } from '../../api/editorContracts';
import type { JournalRevertSelectionDto } from '../../api/journalActionContracts';
import { versionJournalRepository as repository } from '../../api/versionJournalRepository';
import { nextPatchVersion } from '../../api/versionNumbers';
import { useVersionList } from '../../features/versionJournal/useVersionList';
import { useJournalRevert, type JournalSelectionConfirmation } from '../../features/versionJournal/useJournalRevert';
import { MAX_JOURNAL_SELECTION, useJournalSelection } from '../../features/versionJournal/useJournalSelection';
import { useJournalDetails } from '../../features/versionJournal/useJournalDetails';
import { ConfirmDeleteDialog } from '../../components/tokenWorkspace';
import { Checkbox } from '../../components/Checkbox';
import { VirtualJournalRows } from '../../features/versionJournal/VirtualJournalRows';
import type { AutosaveStatus } from '../../api/tokenAutosaveQueue';
import { hasPersistedComponentMutation, waitForDraftAutosaveIdle } from '../../api/draftAutosaveActivity';
import {
    journalSources,
    type JournalActionViewModel,
    type JournalSection,
    type JournalSource,
    type JournalPresenterInput,
} from '../../features/versionJournal/journalPresenter';
import { useJournal, useReloadAfterAutosave, errorCode } from '../../features/versionJournal/useJournal';
import { journalPlatformLabels } from '../../features/versionJournal/journalOrigins';
import { journalColorGroups, journalCreatedTokenDefinitions } from '../../features/versionJournal/journalColorGroups';
import {
    journalColor,
    journalValueText,
    type JournalValue,
    type JournalChangedField,
} from '../../features/versionJournal/journalFields';
import type { JournalPaletteStep } from '../../features/versionJournal/paletteJournalPresentation';
import {
    ActionRow,
    Button,
    Center,
    CenterBody,
    CenterHeader,
    ChangeGroup,
    CountBadge,
    DiffPreview,
    EmptyState,
    FieldList,
    PlatformTabs,
    PlatformTab,
    RelatedChanges,
    RelatedRevertList,
    ColorChangeTree,
    FilterButton,
    Form,
    Inspector,
    InspectorBody,
    InspectorFooter,
    InspectorHeader,
    InspectorRow,
    InspectorSection,
    ItemButton,
    ChangeRow,
    UndoButton,
    List,
    NotesLabel,
    Page,
    PaletteComparison,
    ReleaseNotes,
    ReleaseSection,
    SecondaryButton,
    SelectionBar,
    LoadMoreButton,
    Sidebar,
    SidebarBody,
    SidebarHeader,
    SidebarSection,
    Status,
    ValuePair,
    ValueChip,
    VersionNumberRow,
} from './VersionJournalPages.styles';

interface VersionJournalOutletContext {
    designSystem?: DesignSystem;
    editorContext?: EditorContextKey;
    autosaveStatus?: AutosaveStatus;
    updated: object;
    reload: () => void | Promise<void>;
    editorJournal?: ReturnType<typeof useJournal>;
    refreshChanges?: (changes: DraftChangeDto[], options?: DraftRefreshOptions) => Promise<void>;
}

const DocumentComparison = lazy(() =>
    import('../../features/versionJournal/DocumentComparison').then((module) => ({
        default: module.DocumentComparison,
    })),
);

const sectionLabels: Record<JournalSection | 'all', string> = {
    all: 'Все изменения',
    themes: 'Темы',
    tokens: 'Токены',
    components: 'Компоненты',
    documentation: 'Документация',
};
const sectionDescriptions: Record<JournalSection, string> = {
    themes: 'Параметры и состав тем',
    tokens: 'Определения и значения токенов',
    components: 'Конфигурации компонентов',
    documentation: 'Документы дизайн-системы',
};
const sourceLabels = Object.fromEntries(journalSources.map(({ id, label }) => [id, label])) as Record<
    JournalSource,
    string
>;
const operationLabels: Record<DraftChangeDto['operation'], string> = {
    created: 'Создано',
    updated: 'Изменено',
    deleted: 'Удалено',
};
const changeCount = (count: number) => {
    const ending = count % 100;
    if (ending >= 11 && ending <= 14) return `${count} изменений`;
    if (count % 10 === 1) return `${count} изменение`;
    if (count % 10 >= 2 && count % 10 <= 4) return `${count} изменения`;
    return `${count} изменений`;
};

const formattedDate = (value: string) => {
    const formatter = new Intl.DateTimeFormat('ru', { dateStyle: 'medium', timeStyle: 'short' });
    const date = new Date(value);
    return formatter.format(date);
};

const PreviewValue = ({ value, fieldLabel }: { value: JournalValue; fieldLabel?: string }) => {
    const label = journalValueText(value, fieldLabel);
    const color = journalColor(value);
    const truncate = typeof value === 'string' && /^\[(?:general|additional)\./.test(value);
    return (
        <ValueChip $truncate={truncate} title={label}>
            {color && <i aria-hidden="true" style={{ background: color }} />}
            <b>{label}</b>
        </ValueChip>
    );
};

const PaletteChanges = ({ steps }: { steps: JournalPaletteStep[] }) => {
    const changed = steps.filter((step) => step.before?.toUpperCase() !== step.after?.toUpperCase());
    const changedNumbers = new Set(changed.map(({ step }) => step));
    return (
        <PaletteComparison>
            <p>
                {changed.length
                    ? `Изменено ступеней: ${changed.length} из ${steps.length}. Изменённые отмечены рамкой.`
                    : 'Цвета ступеней не изменились. Изменились только параметры перестроения.'}
            </p>
            {(['before', 'after'] as const).map((side) => (
                <div key={side}>
                    <span>{side === 'before' ? 'Было' : 'Стало'}</span>
                    <div className="palette-comparison-steps">
                        {steps.map((step) => {
                            const value = step[side];
                            const modified = changedNumbers.has(step.step);
                            const label = `Ступень ${step.step}: ${value ?? 'Не задано'}${modified ? ' · изменена' : ''}`;
                            return (
                                <div
                                    key={step.step}
                                    className="palette-comparison-step"
                                    data-changed={modified}
                                    title={label}
                                    aria-label={label}
                                >
                                    <i aria-hidden="true" style={{ backgroundColor: journalColor(value) }} />
                                    <span>
                                        {step.step}
                                        {modified ? ' •' : ''}
                                    </span>
                                </div>
                            );
                        })}
                    </div>
                </div>
            ))}
            {changed.length > 0 && (
                <details>
                    <summary>Точные значения изменённых ступеней</summary>
                    <table aria-label="Изменённые цвета растяжки">
                        <thead>
                            <tr>
                                <th scope="col">Ступень</th>
                                <th scope="col">Было</th>
                                <th scope="col">Стало</th>
                            </tr>
                        </thead>
                        <tbody>
                            {changed.map((step) => (
                                <tr key={step.step}>
                                    <th scope="row">{step.step}</th>
                                    {(['before', 'after'] as const).map((side) => (
                                        <td key={side}>
                                            <span
                                                className="palette-comparison-color"
                                                aria-hidden="true"
                                                style={{ backgroundColor: journalColor(step[side]) }}
                                            />
                                            <code>{step[side] ?? 'Не задано'}</code>
                                        </td>
                                    ))}
                                </tr>
                            ))}
                        </tbody>
                    </table>
                </details>
            )}
        </PaletteComparison>
    );
};

const isTokenCreation = (action: JournalActionViewModel) =>
    action.operation === 'created' &&
    (action.serverAction?.item.entityType ?? action.changes[0]?.entityType) === 'token';

const ChangePreview = ({ action }: { action: JournalActionViewModel }) => {
    if (isTokenCreation(action)) return <small>Создано</small>;
    if (action.source === 'documentation') return <small>Изменён Markdown · DESIGN.md</small>;
    if (action.structural || action.paletteSteps) return null;
    const multiple = action.changedFields.length > 1;
    if (multiple && action.operation !== 'updated') return null;
    const field = action.changedFields.find(({ path }) => /^\/value(?:\/|$)/.test(path)) ?? action.changedFields[0];
    if (!field) return <small>{operationLabels[action.operation]}</small>;
    const comparison = (
        <DiffPreview>
            <PreviewValue value={field.before} fieldLabel={field.label} />
            <i>→</i>
            <PreviewValue value={field.after} fieldLabel={field.label} />
        </DiffPreview>
    );
    if (!multiple) return comparison;
    return (
        <span>
            <small>{field.label}</small>
            {comparison}
        </span>
    );
};

const nextVersion = (versions: DesignSystemVersionDto[]) => nextPatchVersion(versions.map(({ version }) => version));

const journalRevertLabel = (action: JournalActionViewModel) =>
    action.serverAction?.item.grouped ? 'Отменить группу' : 'Отменить изменение';

const JournalFieldList = ({ fields }: { fields: JournalChangedField[] }) => (
    <FieldList>
        {fields.map((field, index) => (
            <div key={`${field.tokenId ?? ''}:${field.platform ?? ''}:${field.mode ?? ''}:${field.path}:${index}`}>
                <dt>{field.label}</dt>
                <dd>
                    <ValuePair>
                        <div>
                            <span>Было</span>
                            <PreviewValue value={field.before} fieldLabel={field.label} />
                        </div>
                        <div>
                            <span>Стало</span>
                            <PreviewValue value={field.after} fieldLabel={field.label} />
                        </div>
                    </ValuePair>
                </dd>
            </div>
        ))}
    </FieldList>
);

const JournalColorFieldList = ({
    fields,
    tokens,
}: {
    fields: JournalChangedField[];
    tokens: JournalPresenterInput['tokens'];
}) => {
    const tree = journalColorGroups(fields, tokens);
    return (
        <>
            {tree.groups.map((group) => (
                <ColorChangeTree key={group.key}>
                    <h3>Подтема: {group.label}</h3>
                    {group.tokens.map((token) => (
                        <article key={token.key}>
                            <h4>{token.label}</h4>
                            {token.states.map((state) => (
                                <section key={state.key}>
                                    <h5>{state.label}</h5>
                                    <JournalFieldList fields={state.fields} />
                                </section>
                            ))}
                        </article>
                    ))}
                </ColorChangeTree>
            ))}
            {tree.other.length > 0 && <JournalFieldList fields={tree.other} />}
        </>
    );
};

const CreatedTokenDetails = ({
    definitions,
}: {
    definitions: ReturnType<typeof journalCreatedTokenDefinitions>;
}) => {
    if (definitions.every((token) => token.type !== 'color' && token.type !== 'gradient')) {
        return <>{definitions.map((token) => (
            <div key={token.id}>
                <InspectorRow><span>Название</span><strong>{token.displayName ?? token.name}</strong></InspectorRow>
                <InspectorRow><span>Код токена</span><strong>{token.name}</strong></InspectorRow>
                {token.description && <InspectorRow><span>Описание</span><strong>{token.description}</strong></InspectorRow>}
            </div>
        ))}</>;
    }
    const tree = journalColorGroups(
        definitions.map((token) => ({
            tokenId: token.id,
            path: '/name',
            label: 'Код токена',
            before: null,
            after: token.name,
        })),
        definitions,
    );
    const byId = new Map(definitions.map((token) => [token.id, token]));
    const descriptions = [
        ...new Set(definitions.map((token) => token.description).filter((value): value is string => Boolean(value))),
    ];
    const types = [...new Set(definitions.map((token) => token.type === 'gradient' ? 'Градиент' : 'Цвет'))];
    return (
        <>
            <InspectorRow>
                <span>Тип</span>
                <strong>{types.join(', ')}</strong>
            </InspectorRow>
            {descriptions.map((description) => (
                <InspectorRow key={description}>
                    <span>Описание</span>
                    <strong>{description}</strong>
                </InspectorRow>
            ))}
            {tree.groups.map((group) => (
                <ColorChangeTree key={group.key}>
                    <h3>Подтема: {group.label}</h3>
                    {group.tokens.map((token) => (
                        <article key={token.key}>
                            <h4>{token.label}</h4>
                            <FieldList>
                                {token.states.flatMap((state) =>
                                    state.fields.map((field) => (
                                        <div key={field.tokenId}>
                                            <dt>
                                                {state.label}
                                                {byId.get(field.tokenId ?? '')?.enabled === false && ' · Выключен'}
                                            </dt>
                                            <dd>
                                                <PreviewValue value={field.after} fieldLabel="Код токена" />
                                            </dd>
                                        </div>
                                    )),
                                )}
                            </FieldList>
                        </article>
                    ))}
                </ColorChangeTree>
            ))}
            {tree.other.length > 0 && (
                <FieldList>
                    {tree.other.map((field) => (
                        <div key={field.tokenId}>
                            <dt>Код токена</dt>
                            <dd>
                                <PreviewValue value={field.after} fieldLabel="Код токена" />
                            </dd>
                        </div>
                    ))}
                </FieldList>
            )}
        </>
    );
};

const JournalDetails = ({
    action: listedAction,
    context,
    onReload,
    snapshotState,
    allowSourceNavigation = true,
    onClose,
    revertState,
    presentation,
    selectionAction,
}: {
    /** Отмена отмеченных строк: заменяет отмену открытой строки, пока выбор не пуст. */
    selectionAction?: { label: string; onRevert: () => void; disabled: boolean };
    action?: JournalActionViewModel;
    context?: EditorContextKey;
    onReload: () => Promise<void>;
    snapshotState: { stale: boolean; onStale: () => Promise<void>; version: () => number };
    allowSourceNavigation?: boolean;
    onClose?: () => void;
    revertState?: ReturnType<typeof useJournalRevert>;
    presentation: Omit<JournalPresenterInput, 'changes' | 'context'>;
}) => {
    const navigate = useNavigate();
    const ownRevertState = useJournalRevert(context, onReload);
    const { revert, reverting, operationError, refreshFailed } = revertState ?? ownRevertState;
    const revertDisabled = Boolean(reverting) || refreshFailed;
    const details = useJournalDetails(context, listedAction, presentation, onReload, snapshotState);
    const action = details.action;
    const tabId = useId();
    const [platformSelection, setPlatformSelection] = useState<{ action: string; platform: string }>();
    const platformRank: Record<string, number> = { web: 0, ios: 1, android: 2 };
    const platforms = [
        ...new Set(action?.changedFields.flatMap((field) => (field.platform ? [field.platform] : [])) ?? []),
    ].sort((left, right) => (platformRank[left] ?? 99) - (platformRank[right] ?? 99));
    const preferred = action?.serverAction?.item.origins?.[0]?.platform;
    const selectedForAction = platformSelection?.action === action?.key ? platformSelection?.platform : undefined;
    const selectedPlatform = [selectedForAction, preferred, ...platforms].find((platform) =>
        platforms.includes(platform ?? ''),
    );
    const fields =
        action?.changedFields.filter((field) => !field.platform || field.platform === selectedPlatform) ?? [];
    const hasOrigins = Boolean(action?.serverAction?.item.origins?.length);
    const direct = fields.filter((field) => field.role === 'direct');
    const derived = fields.filter((field) => field.role === 'derived');
    const other = fields.filter((field) => field.role !== 'direct' && field.role !== 'derived');
    const createdDefinitions = journalCreatedTokenDefinitions(action?.changes ?? []);
    const createdIds = new Set(createdDefinitions.map((token) => token.id));
    const remainingFields = fields.filter((field) => field.platform || !createdIds.has(field.tokenId ?? ''));
    if (!action) {
        return (
            <Inspector aria-label="Подробности изменения">
                <InspectorBody>
                    <Status role={details.error ? 'alert' : 'status'}>
                        {details.error ??
                            (details.loading
                                ? 'Загрузка подробностей…'
                                : 'Выберите изменение, чтобы увидеть подробности.')}
                    </Status>
                    {details.error && <SecondaryButton type="button" onClick={() => void details.refresh().catch(() => undefined)}>Обновить журнал</SecondaryButton>}
                </InspectorBody>
            </Inspector>
        );
    }

    return (
        <Inspector aria-label="Подробности изменения">
            <InspectorHeader>
                <strong>{action.title}</strong>
                <span>
                    {[
                        operationLabels[action.operation],
                        action.serverAction?.item.grouped ? 'Пакет' : action.platformLabel,
                        action.groupLabel && `Группа: ${action.groupLabel}`,
                        action.actorLabel,
                    ]
                        .filter(Boolean)
                        .join(' · ')}
                </span>
                {action.originDescriptions?.map((description) => (
                    <small key={description}>Источник: {description}</small>
                ))}
                <small>{formattedDate(action.changedAt)}</small>
            </InspectorHeader>
            <InspectorBody>
                {platforms.length > 1 && (
                    <PlatformTabs role="tablist" aria-label="Платформы изменения">
                        {platforms.map((platform, index) => (
                            <PlatformTab
                                key={platform}
                                type="button"
                                role="tab"
                                id={`${tabId}-${platform}`}
                                aria-controls={`${tabId}-panel`}
                                aria-selected={platform === selectedPlatform}
                                $selected={platform === selectedPlatform}
                                tabIndex={platform === selectedPlatform ? 0 : -1}
                                onClick={() => setPlatformSelection({ action: action.key, platform })}
                                onKeyDown={(event) => {
                                    let next = index;
                                    if (event.key === 'ArrowRight') next = (index + 1) % platforms.length;
                                    else if (event.key === 'ArrowLeft')
                                        next = (index + platforms.length - 1) % platforms.length;
                                    else if (event.key === 'Home') next = 0;
                                    else if (event.key === 'End') next = platforms.length - 1;
                                    else return;
                                    event.preventDefault();
                                    setPlatformSelection({ action: action.key, platform: platforms[next] });
                                    event.currentTarget.parentElement
                                        ?.querySelectorAll<HTMLButtonElement>('[role="tab"]')
                                        [next]?.focus();
                                }}
                            >
                                {journalPlatformLabels[platform] ?? platform}
                            </PlatformTab>
                        ))}
                    </PlatformTabs>
                )}
                <InspectorSection
                    $compactHeading
                    id={`${tabId}-panel`}
                    role={platforms.length > 1 ? 'tabpanel' : undefined}
                    aria-labelledby={platforms.length > 1 ? `${tabId}-${selectedPlatform}` : undefined}
                >
                    <h2>{createdDefinitions.length ? 'Создание токена' : hasOrigins ? 'Исходная правка' : 'Изменения'}</h2>
                    {action.source === 'documentation' ? (
                        <Suspense fallback={<p role="status">Загрузка сравнения…</p>}>
                            <DocumentComparison
                                before={String(action.changes[0]?.previousValue?.content ?? '')}
                                after={String(action.changes[0]?.currentValue?.content ?? '')}
                            />
                        </Suspense>
                    ) : createdDefinitions.length > 0 ? (
                        <>
                            <CreatedTokenDetails definitions={createdDefinitions} />
                            {remainingFields.length > 0 && (
                                <JournalColorFieldList fields={remainingFields} tokens={presentation.tokens} />
                            )}
                        </>
                    ) : hasOrigins ? (
                        <>
                            {direct.length > 0 ? (
                                <JournalColorFieldList fields={direct} tokens={presentation.tokens} />
                            ) : (
                                <Status>В загруженном составе этой платформы нет отдельной исходной правки.</Status>
                            )}
                            {derived.length > 0 && (
                                <RelatedChanges open={direct.length === 0}>
                                    <summary>Связанные изменения</summary>
                                    <JournalColorFieldList fields={derived} tokens={presentation.tokens} />
                                </RelatedChanges>
                            )}
                            {other.length > 0 && (
                                <>
                                    <h3>Другие изменения</h3>
                                    <JournalFieldList fields={other} />
                                </>
                            )}
                        </>
                    ) : (
                        <>
                            {action.serverAction?.item.grouped && action.source === 'colors' && !isTokenCreation(action) && (
                                <Status>
                                    Исходное поле для этого действия не сохранено. Показан его фактический состав.
                                </Status>
                            )}
                            <JournalColorFieldList fields={fields} tokens={presentation.tokens} />
                        </>
                    )}
                    {details.error && <JournalRefreshNotice message={details.error} onRefresh={details.refresh} />}
                    {details.hasMore && (
                        <SecondaryButton
                            type="button"
                            disabled={details.loading}
                            onClick={() => void details.loadMore()}
                        >
                            {details.loading ? 'Загрузка…' : 'Загрузить ещё изменения группы'}
                        </SecondaryButton>
                    )}
                </InspectorSection>
                {action.paletteSteps && (
                    <InspectorSection>
                        <h2>Цвета растяжки</h2>
                        <PaletteChanges steps={action.paletteSteps} />
                    </InspectorSection>
                )}
                <InspectorSection>
                    <h2>Сведения</h2>
                    <InspectorRow>
                        <span>Область</span>
                        <strong>
                            {action.serverAction?.item.sources.map((source) => sourceLabels[source]).join(' · ') ??
                                sourceLabels[action.source]}
                        </strong>
                    </InspectorRow>
                    <InspectorRow>
                        <span>Автор</span>
                        <strong>{action.actorLabel}</strong>
                    </InspectorRow>
                    <InspectorRow>
                        <span>Дата</span>
                        <strong>{formattedDate(action.changedAt)}</strong>
                    </InspectorRow>
                </InspectorSection>
                {!revertState && operationError && <Status role="alert">{operationError}</Status>}
            </InspectorBody>
            <InspectorFooter>
                {allowSourceNavigation && action.navigation.kind !== 'unavailable' && (
                    <SecondaryButton
                        type="button"
                        disabled={revertDisabled}
                        onClick={() => {
                            if (action.navigation.kind !== 'unavailable') {
                                navigate({ pathname: action.navigation.pathname, search: action.navigation.search });
                            }
                        }}
                    >
                        Перейти к источнику
                    </SecondaryButton>
                )}
                {allowSourceNavigation && action.navigation.kind === 'unavailable' && (
                    <Status>Источник больше недоступен.</Status>
                )}
                {!allowSourceNavigation && (
                    <Status>Чтобы открыть эту версию в редакторе, выберите её в верхней панели.</Status>
                )}
                {(selectionAction || action.canRevert) && (
                    <SecondaryButton
                        type="button"
                        disabled={selectionAction?.disabled ?? revertDisabled}
                        onClick={() => (selectionAction ? selectionAction.onRevert() : void revert(action))}
                    >
                        <ArrowBackOutline aria-hidden="true" focusable="false" />
                        {reverting ? 'Отменяем…' : (selectionAction?.label ?? journalRevertLabel(action))}
                    </SecondaryButton>
                )}
                {onClose && (
                    <SecondaryButton type="button" onClick={onClose}>
                        К сведениям о версии
                    </SecondaryButton>
                )}
            </InspectorFooter>
        </Inspector>
    );
};

/** Состав отмены выбора: состояние расчёта, связанные изменения и разделы общих пакетов. */
const SelectionRevertSummary = ({
    confirmation,
    related,
    filter,
    actorLabels,
    onRetry,
}: {
    confirmation: JournalSelectionConfirmation;
    related: JournalActionViewModel[];
    filter: JournalSource | 'all';
    actorLabels: Record<string, string>;
    onRetry: () => void;
}) => {
    const { plan, planError } = confirmation;
    if (planError)
        return (
            <Status role="alert">
                <p>{planError}</p>
                <SecondaryButton type="button" onClick={onRetry}>
                    Повторить расчёт
                </SecondaryButton>
            </Status>
        );
    if (!plan) return <Status role="status">Проверяем изменения, которые затронет отмена…</Status>;
    const otherSources = plan.affectedSources.filter((source) => filter !== 'all' && source !== filter);
    return (
        <>
            <p>
                Будет отменено: {changeCount(plan.selectedCount)} из выбора и все связанные с ним. Пакеты отменяются
                целиком, на всех платформах и во всех темах.
            </p>
            {plan.blockedReason && (
                <p role="alert">
                    Выбранные изменения нельзя отменить из-за зависимых данных. Снимите часть выбора или отмените
                    раздел целиком.
                </p>
            )}
            {related.length > 0 ? (
                <>
                    <strong>Будет отменено вместе с выбранным: {changeCount(related.length)}</strong>
                    <RelatedRevertList aria-label="Связанные изменения">
                        {related.map((action) => (
                            <li key={action.key}>
                                <span>{action.title}</span>
                                <small>
                                    {[
                                        sourceLabels[action.source as JournalSource],
                                        action.platformLabel,
                                        action.serverAction?.item.actorId
                                            ? (actorLabels[action.serverAction.item.actorId] ??
                                              action.serverAction.item.actorId)
                                            : undefined,
                                    ]
                                        .filter(Boolean)
                                        .join(' · ')}
                                </small>
                            </li>
                        ))}
                    </RelatedRevertList>
                </>
            ) : (
                <p>Связанных изменений нет.</p>
            )}
            {otherSources.length > 0 && (
                <p role="alert">
                    Отмена также затронет разделы: {otherSources.map((source) => sourceLabels[source]).join(', ')}.
                </p>
            )}
        </>
    );
};

const JournalRefreshNotice = ({ message, onRefresh }: { message?: string; onRefresh: () => Promise<void> }) => (
    <Status role={message ? 'alert' : 'status'}>
        <p>{message ?? 'Журнал изменился. Загруженные записи сохранены. Обновите журнал для продолжения.'}</p>
        <SecondaryButton type="button" onClick={() => void onRefresh().catch(() => undefined)}>Обновить журнал</SecondaryButton>
    </Status>
);

export const DesignSystemChangesPage = () => {
    const { designSystem, editorContext, autosaveStatus, editorJournal, refreshChanges } =
        useOutletContext<VersionJournalOutletContext>();
    const components = useMemo(() => designSystem?.getComponentsData() ?? [], [designSystem]);
    const ownJournal = useJournal(
        editorJournal ? undefined : editorContext,
        components,
        designSystem,
        designSystem?.getParameters()?.readOnly !== false,
    );
    const journal = editorJournal ?? ownJournal;
    const [filter, setFilter] = useState<JournalSource | 'all'>('all');
    const filtered = journal.actions;
    const total = journal.actionPage?.summary?.total ?? journal.total ?? 0;
    const sourceCounts = journal.actionPage?.summary?.sources;
    const affectedSources = journal.actionPage?.summary?.affectedSources;
    useEffect(() => journal.setSource(filter === 'all' ? undefined : filter), [filter, journal.setSource]);
    const revertState = useJournalRevert(editorContext, journal.reloadChecked, refreshChanges);
    const sourceConfirmation = revertState.confirmation?.kind === 'source' ? revertState.confirmation : undefined;
    const otherAffectedSources = sourceConfirmation
        ? sourceConfirmation.affectedSources.filter((source) => source !== sourceConfirmation.source)
        : [];
    const [selectedKey, setSelectedKey] = useState<string>();
    const selected = filtered.find(({ key }) => key === selectedKey) ?? filtered[0];
    const draftContext = journal.actionPage?.context;
    const editable = Boolean(
        editorContext &&
            !editorContext.versionId &&
            designSystem?.getParameters()?.readOnly === false &&
            draftContext?.draftId &&
            Number.isSafeInteger(draftContext.draftRevision),
    );
    const filterTotal = filter === 'all' ? total : (sourceCounts?.[filter] ?? 0);
    const selection = useJournalSelection(filter, journal.actionPage?.snapshot);
    const selectedCount = selection.count(filterTotal);
    const allSelected = selection.allState(filterTotal);
    // Выбор по фильтру опирается на сводку загруженного фильтра; во время команды флажки заблокированы.
    const selectionLocked =
        !editable || journal.loading || (filter !== 'all' && journal.source !== filter) || Boolean(revertState.reverting);
    const latestDraft = useRef(draftContext);
    latestDraft.current = draftContext;
    const selectionConfirmation =
        revertState.confirmation?.kind === 'selection' ? revertState.confirmation : undefined;
    // Пока выбор не пуст, кнопка подробностей отменяет его: одна отмеченная строка сохраняет свою подпись.
    const selectionAction = useMemo(() => {
        if (selectedCount === 0) return undefined;
        const checked = selectedCount === 1 ? filtered.find(({ key }) => selection.isSelected(key)) : undefined;
        return {
            label: checked ? journalRevertLabel(checked) : 'Отменить выбранные',
            disabled: selectionLocked || revertState.refreshFailed,
            onRevert: () => requestSelectionRevert(selection.selection(filterTotal)!),
        };
    }, [selectedCount, filtered, selection, selectionLocked, revertState.refreshFailed, filterTotal]);
    const relatedRows = useMemo(
        () => (selectionConfirmation?.plan ? journal.presentActions(selectionConfirmation.plan.related) : []),
        [selectionConfirmation?.plan, journal.presentActions],
    );
    const requestSelectionRevert = (chosen: JournalRevertSelectionDto) => {
        revertState.requestSelectionRevert(chosen, () => {
            const current = latestDraft.current;
            return current?.draftId && Number.isSafeInteger(current.draftRevision)
                ? { draftId: current.draftId, draftRevision: current.draftRevision! }
                : undefined;
        });
    };
    useEffect(() => {
        setFilter('all');
        setSelectedKey(undefined);
    }, [editorContext?.designSystemId]);
    useReloadAfterAutosave(editorJournal ? undefined : autosaveStatus, journal.notifyChanged);
    const groups = [
        { source: filter, label: filter === 'all' ? 'Все изменения' : sourceLabels[filter], actions: filtered },
    ];

    return (
        <Page>
            <Sidebar aria-label="Фильтры журнала">
                <SidebarHeader>
                    <strong>Черновик изменений</strong>
                </SidebarHeader>
                <SidebarBody>
                    <SidebarSection>
                        <List>
                            <FilterButton
                                $selected={filter === 'all'}
                                aria-pressed={filter === 'all'}
                                onClick={() => {
                                    setFilter('all');
                                    setSelectedKey(undefined);
                                }}
                            >
                                <span>Все изменения</span>
                                {total > 0 && <CountBadge>{total}</CountBadge>}
                            </FilterButton>
                        </List>
                    </SidebarSection>
                    <SidebarSection>
                        <small>По источнику</small>
                        <List>
                            {journalSources.map(({ id, label }) => (
                                <FilterButton
                                    key={id}
                                    $selected={filter === id}
                                    aria-pressed={filter === id}
                                    onClick={() => {
                                        setFilter(id);
                                        setSelectedKey(undefined);
                                    }}
                                >
                                    <span>{label}</span>
                                    {Boolean(sourceCounts?.[id]) && <CountBadge>{sourceCounts?.[id]}</CountBadge>}
                                </FilterButton>
                            ))}
                        </List>
                    </SidebarSection>
                </SidebarBody>
            </Sidebar>
            <Center aria-label="Список изменений">
                <CenterHeader>
                    <SelectionBar>
                        {editable && (
                            <label>
                                <Checkbox
                                    aria-label="Выбрать всё"
                                    checked={allSelected === 'all'}
                                    ref={(input) => {
                                        if (input) input.indeterminate = allSelected === 'some';
                                    }}
                                    disabled={selectionLocked}
                                    onChange={() => selection.toggleAll(filterTotal)}
                                />
                            </label>
                        )}
                        <strong>{filter === 'all' ? 'Все изменения' : sourceLabels[filter]}</strong>
                        <span>{changeCount(filterTotal)}</span>
                    </SelectionBar>
                    <SelectionBar>
                        <span aria-live="polite">{selectedCount > 0 && `Выбрано: ${changeCount(selectedCount)}`}</span>
                    {editorContext &&
                        !editorContext.versionId &&
                        designSystem?.getParameters()?.readOnly === false &&
                        journal.actionPage?.context.draftId &&
                        Number.isSafeInteger(journal.actionPage.context.draftRevision) &&
                        (filter === 'all' ? total > 0 : (sourceCounts?.[filter] ?? 0) > 0) && (
                            <SecondaryButton
                                type="button"
                                disabled={
                                    Boolean(revertState.reverting) ||
                                    revertState.refreshFailed ||
                                    journal.loading ||
                                    Boolean(journal.error) ||
                                    (filter !== 'all' &&
                                        (journal.source !== filter || !affectedSources?.includes(filter)))
                                }
                                onClick={() => {
                                    const { draftId, draftRevision } = journal.actionPage!.context;
                                    if (filter === 'all') revertState.requestDraftReset(draftId!, draftRevision!);
                                    else if (affectedSources) {
                                        revertState.requestSourceReset(
                                            draftId!,
                                            draftRevision!,
                                            filter,
                                            sourceCounts![filter],
                                            affectedSources,
                                        );
                                    }
                                }}
                            >
                                <ArrowBackOutline aria-hidden="true" focusable="false" />
                                {filter === 'all' ? 'Отменить весь черновик' : 'Отменить изменения раздела'}
                            </SecondaryButton>
                        )}
                    </SelectionBar>
                </CenterHeader>
                <CenterBody>
                    {journal.loading && <Status role="status">Загрузка журнала…</Status>}
                    {selection.limitReached && (
                        <Status role="alert">
                            Можно отметить или исключить не больше {MAX_JOURNAL_SELECTION} изменений. Используйте
                            «Выбрать всё» или отмену раздела.
                        </Status>
                    )}
                    {journal.error && (
                        <Status role="alert">
                            {journal.error}
                            <ActionRow>
                                <Button onClick={() => void journal.reload()}>Повторить</Button>
                            </ActionRow>
                        </Status>
                    )}
                    {(revertState.operationError || revertState.refreshFailed) && (
                        <Status role="alert">
                            {revertState.operationError}
                            {revertState.refreshFailed && (
                                <ActionRow>
                                    <Button
                                        type="button"
                                        disabled={Boolean(revertState.reverting)}
                                        onClick={() => void revertState.retryRefresh()}
                                    >
                                        Повторить загрузку данных
                                    </Button>
                                </ActionRow>
                            )}
                        </Status>
                    )}
                    {!journal.loading && !journal.error && filtered.length === 0 && (
                        <EmptyState>
                            <h2>Изменений пока нет</h2>
                            <p>
                                {filter === 'all'
                                    ? 'Неопубликованных изменений нет. Вернитесь в редактор, чтобы изменить дизайн-систему.'
                                    : 'По этому источнику изменений пока нет.'}
                            </p>
                        </EmptyState>
                    )}
                    {!journal.loading &&
                        groups.map(({ source, actions }) => (
                            <ChangeGroup key={source}>
                                <VirtualJournalRows items={actions}>
                                    {(action) => (
                                        <ChangeRow
                                            key={action.key}
                                            $selected={selected?.key === action.key}
                                            $selectable={editable}
                                        >
                                            {editable && (
                                                <Checkbox
                                                    aria-label={`Выбрать: ${[action.title, action.revertPaths && action.changedFields[0]?.label, sourceLabels[action.source], action.platformLabel].filter(Boolean).join(' · ')}`}
                                                    checked={selection.isSelected(action.key)}
                                                    disabled={selectionLocked || selection.blocked(action.key)}
                                                    onChange={() => selection.toggle(action.key)}
                                                />
                                            )}
                                            <ItemButton
                                                type="button"
                                                $selected={selected?.key === action.key}
                                                aria-pressed={selected?.key === action.key}
                                                onClick={() => setSelectedKey(action.key)}
                                            >
                                                <span>
                                                    <strong>{action.title}</strong>
                                                    <small>
                                                        {[
                                                            isTokenCreation(action)
                                                                ? 'Создание токена'
                                                                : [...new Set(action.changedFields.map(({ label }) => label))].join(', '),
                                                            action.platformLabel,
                                                            action.groupLabel && `Группа: ${action.groupLabel}`,
                                                        ]
                                                            .filter(Boolean)
                                                            .join(' · ')}
                                                    </small>
                                                </span>
                                                <ChangePreview action={action} />
                                            </ItemButton>
                                            {action.canRevert && (
                                                <UndoButton
                                                    type="button"
                                                    aria-label={`${journalRevertLabel(action)}: ${[action.title, action.revertPaths && action.changedFields[0]?.label, action.platformLabel].filter(Boolean).join(' · ')}`}
                                                    title={journalRevertLabel(action)}
                                                    disabled={
                                                        Boolean(revertState.reverting) || revertState.refreshFailed
                                                    }
                                                    onClick={() => void revertState.revert(action)}
                                                >
                                                    <ArrowBackOutline aria-hidden="true" focusable="false" />
                                                </UndoButton>
                                            )}
                                        </ChangeRow>
                                    )}
                                </VirtualJournalRows>
                            </ChangeGroup>
                        ))}
                    {journal.stale && <JournalRefreshNotice onRefresh={journal.reload} />}
                    {journal.pageError && <Status role="alert">{journal.pageError}</Status>}
                    {!journal.stale && journal.actionPage?.nextCursor && (
                        <LoadMoreButton
                            type="button"
                            disabled={journal.loadingMore}
                            onClick={() => void journal.loadMore()}
                        >
                            {journal.loadingMore ? 'Загрузка…' : 'Загрузить ещё'}
                        </LoadMoreButton>
                    )}
                </CenterBody>
            </Center>
            <JournalDetails
                action={selected}
                presentation={{ ...journal, components, readOnly: !selected?.canRevert }}
                context={editorContext}
                onReload={journal.reloadChecked}
                snapshotState={{ stale: journal.stale, onStale: journal.notifyChanged, version: journal.changeVersion }}
                revertState={revertState}
                selectionAction={selectionAction}
            />
            {revertState.confirmation && (
                <ConfirmDeleteDialog
                    titleId="journal-revert-title"
                    title={
                        revertState.confirmation.kind === 'selection'
                            ? 'Отменить выбранные изменения?'
                            : revertState.confirmation.kind === 'group'
                            ? 'Отменить всю группу?'
                            : revertState.confirmation.kind === 'source'
                              ? `Отменить изменения раздела «${sourceLabels[revertState.confirmation.source]}»?`
                              : 'Отменить весь черновик?'
                    }
                    meta="Черновик дизайн-системы"
                    confirmLabel="Отменить изменения"
                    cancelLabel="Вернуться"
                    busy={Boolean(revertState.reverting)}
                    // Отмену выбора подтверждает только готовый расчёт без blockedReason.
                    confirmDisabled={Boolean(selectionConfirmation) && selectionConfirmation?.plan?.blockedReason !== null}
                    error={null}
                    onCancel={revertState.cancelConfirmation}
                    onConfirm={() => void revertState.confirm()}
                >
                    {selectionConfirmation ? (
                        <SelectionRevertSummary
                            confirmation={selectionConfirmation}
                            related={relatedRows}
                            filter={filter}
                            actorLabels={journal.actorLabels}
                            onRetry={() => requestSelectionRevert(selectionConfirmation.selection)}
                        />
                    ) : revertState.confirmation.kind === 'group' ? (
                        <p>
                            Будет отменён весь актуальный состав группы на всех платформах, включая изменения вне
                            текущего фильтра и незагруженные строки.
                        </p>
                    ) : revertState.confirmation.kind === 'source' ? (
                        <>
                            <p>
                                Отмена затронет {changeCount(revertState.confirmation.count)} раздела на всех платформах
                                и во всех темах, включая незагруженные страницы. Пакеты отменяются целиком.
                            </p>
                            {otherAffectedSources.length > 0 && (
                                <p role="alert">
                                    Общие пакеты также затрагивают разделы:{' '}
                                    {otherAffectedSources.map((source) => sourceLabels[source]).join(', ')}. Их
                                    изменения в этих пакетах тоже будут отменены.
                                </p>
                            )}
                        </>
                    ) : (
                        <p>
                            Будут отменены изменения всех участников во всех темах и разделах, включая незагруженные
                            страницы. Выбор версии Core и публичность сохранятся.
                        </p>
                    )}
                </ConfirmDeleteDialog>
            )}
        </Page>
    );
};

export const DesignSystemVersionsPage = () => {
    const {
        designSystem,
        editorContext,
        autosaveStatus,
        editorJournal,
        reload: reloadEditor,
    } = useOutletContext<VersionJournalOutletContext>();
    const [searchParams, setSearchParams] = useSearchParams();
    const publicRead = Boolean(editorContext && isPublicDsRead(editorContext));
    // Публичному просмотру журнал и черновик не принадлежат: исключаем их контекст один раз.
    const projectContext = publicRead ? undefined : editorContext;
    const projectJournal = publicRead ? undefined : editorJournal;
    const {
        versions,
        loading: versionsLoading,
        error: versionsError,
        reload: reloadVersions,
    } = useVersionList(editorContext);
    const latestVersion = [...versions].sort((left, right) => right.sequenceNumber - left.sequenceNumber)[0];
    const selectedVersionId =
        searchParams.get('historyVersionId') ??
        (publicRead ? (editorContext?.versionId ?? latestVersion?.id) : undefined);
    const historicalContext = useMemo(
        () => (projectContext ? { ...projectContext, versionId: selectedVersionId } : undefined),
        [projectContext, selectedVersionId],
    );
    const components = useMemo(() => designSystem?.getComponentsData() ?? [], [designSystem]);
    const reusableHistory = selectedVersionId === projectContext?.versionId ? projectJournal : undefined;
    const ownJournal = useJournal(
        reusableHistory ? undefined : historicalContext,
        components,
        designSystem,
        Boolean(selectedVersionId || designSystem?.getParameters()?.readOnly),
        Boolean(designSystem),
    );
    const journal = reusableHistory ?? ownJournal;
    useEffect(() => journal.setSource(undefined), [journal.setSource]);
    const draftContext = useMemo(
        () => (projectContext ? { ...projectContext, versionId: undefined } : undefined),
        [projectContext],
    );
    const reusableDraft = projectContext?.versionId ? undefined : projectJournal;
    const backgroundDraftJournal = useJournal(
        selectedVersionId && !reusableDraft ? draftContext : undefined,
        components,
        designSystem,
        true,
    );
    const draftJournal = selectedVersionId ? (reusableDraft ?? backgroundDraftJournal) : journal;
    const navigate = useNavigate();
    const [version, setVersion] = useState('0.1.0');
    const [changelog, setChangelog] = useState('');
    const [publishing, setPublishing] = useState(false);
    const [publicationResult, setPublicationResult] = useState<string>();
    const [selectedHistoryActionKey, setSelectedHistoryActionKey] = useState<string>();
    const readOnly = Boolean(selectedVersionId) || designSystem?.getParameters()?.readOnly !== false;

    useEffect(() => {
        setVersion('0.1.0');
        setChangelog('');
        setPublicationResult(undefined);
        setSelectedHistoryActionKey(undefined);
    }, [editorContext?.designSystemId]);

    useEffect(() => {
        if (!versionsLoading && !versionsError)
            setVersion((current) => (current === '0.1.0' ? nextVersion(versions) : current));
    }, [versions, versionsLoading, versionsError]);
    useReloadAfterAutosave(editorJournal ? undefined : autosaveStatus, journal.notifyChanged);

    const selectVersion = (id?: string) => {
        const next = new URLSearchParams(searchParams);
        if (id) next.set('historyVersionId', id);
        else next.delete('historyVersionId');
        setSelectedHistoryActionKey(undefined);
        setSearchParams(next);
    };
    const selectedHistoryAction = selectedVersionId
        ? journal.actions.find(({ key }) => key === selectedHistoryActionKey)
        : undefined;
    const selectAction = (action: JournalActionViewModel) => {
        if (selectedVersionId) {
            setSelectedHistoryActionKey(action.key);
        } else if (action.navigation.kind !== 'unavailable') {
            const next = new URLSearchParams(action.navigation.search);
            if (editorContext?.versionId) next.set('versionId', editorContext.versionId);
            else next.delete('versionId');
            navigate({ pathname: action.navigation.pathname, search: next.toString() });
        }
    };
    const selectedVersion = versions.find(({ id }) => id === selectedVersionId);
    const validVersion = /^\d+\.\d+\.\d+$/.test(version);
    const compatibility = useCoreCompatibility(historicalContext);
    const compatibilitySummary = compatibilityStatus(compatibility.report, compatibility.error);
    const checkedCompatibility = compatibility.error ? undefined : compatibility.report;
    const canPublish =
        checkedCompatibility?.blockingCount === 0 &&
        !readOnly &&
        !versionsLoading &&
        validVersion &&
        journal.actions.length > 0 &&
        !publishing;
    const publish = async (event: FormEvent) => {
        event.preventDefault();
        if (!canPublish || !editorContext) return;
        setPublishing(true);
        try {
            try {
                await waitForDraftAutosaveIdle(editorContext, 10_000);
            } catch {
                setPublicationResult(
                    'Изменения ещё не сохранены. Дождитесь завершения автосохранения и повторите публикацию.',
                );
                return;
            }
            if (hasPersistedComponentMutation(editorContext)) {
                setPublicationResult(
                    'Есть несохранённое изменение компонента. Откройте редактор компонентов, дождитесь сохранения и повторите публикацию.',
                );
                return;
            }
            const current = await repository.getDesignSystem(editorContext);
            if (!current.draftId || current.draftRevision == null) throw new Error('Активный черновик недоступен');
            const published = await repository.publish(
                editorContext,
                current.draftId,
                current.draftRevision,
                version,
                changelog.trim(),
                crypto.randomUUID(),
                compatibility.report?.context.coreSelectionRevision,
            );
            setPublicationResult(`Версия ${published.version} создана`);
            setChangelog('');
            setVersion(nextVersion([...versions, published]));
            await Promise.resolve(reloadEditor());
            await reloadVersions();
        } catch (cause) {
            if (['DRAFT_STALE', 'CORE_SELECTION_STALE'].includes(errorCode(cause) ?? '')) {
                compatibility.reload();
                setPublicationResult(
                    'Черновик изменился. Состав публикации обновлён; проверьте его и повторите публикацию.',
                );
                await Promise.resolve(reloadEditor());
                await Promise.all([reloadVersions(), journal.reload()]);
            } else {
                setPublicationResult('Не удалось создать версию. Черновик не опубликован.');
            }
        } finally {
            setPublishing(false);
        }
    };
    const actionGroups = (['themes', 'tokens', 'components'] as JournalSection[])
        .map((section) => ({ section, actions: journal.actions.filter((action) => action.section === section) }))
        .filter(({ actions }) => actions.length > 0);
    const versionTitle = selectedVersion
        ? `v${selectedVersion.version}`
        : selectedVersionId
          ? 'Версия не найдена'
          : `v${version}`;

    return (
        <Page $withoutInspector={publicRead}>
            <Sidebar aria-label="Версии дизайн-системы">
                <SidebarHeader>
                    <strong>Версии</strong>
                </SidebarHeader>
                <SidebarBody>
                    {!publicRead && (
                        <SidebarSection>
                            <List>
                                <FilterButton
                                    aria-label="Черновик публикации"
                                    $selected={!selectedVersionId}
                                    aria-pressed={!selectedVersionId}
                                    onClick={() => selectVersion()}
                                >
                                    <span>Черновик публикации</span>
                                    {!draftJournal.loading &&
                                        !draftJournal.error &&
                                        draftJournal.actions.length > 0 && (
                                            <CountBadge>{draftJournal.total ?? draftJournal.actions.length}</CountBadge>
                                        )}
                                </FilterButton>
                            </List>
                        </SidebarSection>
                    )}
                    <SidebarSection>
                        <small>Опубликованные</small>
                        <List>
                            {versions.map((item) => (
                                <FilterButton
                                    key={item.id}
                                    $selected={item.id === selectedVersionId}
                                    aria-pressed={item.id === selectedVersionId}
                                    onClick={() => selectVersion(item.id)}
                                >
                                    <span>v{item.version}</span>
                                    <span>{item.id === latestVersion?.id ? 'Текущая' : ''}</span>
                                </FilterButton>
                            ))}
                        </List>
                    </SidebarSection>
                    {versionsLoading && <Status role="status">Загрузка версий…</Status>}
                    {versionsError && (
                        <Status role="alert">
                            {versionsError}
                            <ActionRow>
                                <Button onClick={() => void reloadVersions()}>Повторить</Button>
                            </ActionRow>
                        </Status>
                    )}
                    {!versionsLoading && !versionsError && versions.length === 0 && (
                        <Status>
                            Опубликованных версий пока нет. Первая появится после публикации непустого черновика.
                        </Status>
                    )}
                </SidebarBody>
            </Sidebar>
            <Center aria-label="Состав версии">
                <CenterHeader>
                    <strong>{versionTitle}</strong>
                    <span>
                        {selectedVersion
                            ? `Опубликована · ${formattedDate(selectedVersion.publishedAt)}`
                            : selectedVersionId
                              ? 'Недоступна'
                              : `Черновик публикации · ${changeCount(journal.total ?? journal.actions.length)}`}
                    </span>
                </CenterHeader>
                <CenterBody>
                    {!versionsLoading && selectedVersionId && !selectedVersion && (
                        <EmptyState role="alert">
                            <h2>Версия не найдена</h2>
                            <p>Выбранная версия не существует или больше недоступна.</p>
                        </EmptyState>
                    )}
                    {(selectedVersion || (!publicRead && !selectedVersionId)) && (
                        <Form id="version-publication-form" onSubmit={publish}>
                            <ReleaseSection>
                                <h2>Версия</h2>
                                {selectedVersion ? (
                                    <InspectorRow>
                                        <span>Номер версии</span>
                                        <strong>v{selectedVersion.version}</strong>
                                    </InspectorRow>
                                ) : (
                                    <VersionNumberRow>
                                        <span>
                                            <strong>Номер версии</strong>
                                            <small>
                                                Текущая версия ·{' '}
                                                {latestVersion ? `v${latestVersion.version}` : 'ещё не опубликована'}
                                            </small>
                                        </span>
                                        <input
                                            aria-label="Номер версии"
                                            value={version}
                                            onChange={(event) => setVersion(event.target.value)}
                                            disabled={readOnly}
                                            aria-invalid={!validVersion}
                                        />
                                    </VersionNumberRow>
                                )}
                                {!validVersion && !selectedVersionId && (
                                    <Status role="alert">Используйте формат major.minor.patch</Status>
                                )}
                            </ReleaseSection>
                            <ReleaseSection>
                                <h2>Примечания к версии</h2>
                                {selectedVersion ? (
                                    <ReleaseNotes>{selectedVersion.changelog}</ReleaseNotes>
                                ) : (
                                    <NotesLabel>
                                        <span>Описание</span>
                                        <textarea
                                            aria-label="Описание"
                                            placeholder="Необязательно"
                                            value={changelog}
                                            onChange={(event) => setChangelog(event.target.value)}
                                            disabled={readOnly}
                                        />
                                    </NotesLabel>
                                )}
                            </ReleaseSection>
                            {!publicRead && (
                                <ReleaseSection>
                                    <h2>Включённые изменения</h2>
                                    {journal.loading && <Status role="status">Загрузка состава…</Status>}
                                    {journal.error && (
                                        <Status role="alert">
                                            {journal.error}
                                            <ActionRow>
                                                <Button type="button" onClick={() => void journal.reload()}>
                                                    Повторить
                                                </Button>
                                            </ActionRow>
                                        </Status>
                                    )}
                                    {!journal.loading && !journal.error && journal.actions.length === 0 && (
                                        <Status>Публиковать нечего. Откройте редактор и внесите изменения.</Status>
                                    )}
                                    {!journal.loading &&
                                        actionGroups.map(({ section, actions }) => (
                                            <ChangeGroup key={section}>
                                                <h2>
                                                    {sectionLabels[section]} · {actions.length}
                                                </h2>
                                                <VirtualJournalRows items={actions}>
                                                    {(action) => (
                                                        <ItemButton
                                                            type="button"
                                                            key={action.key}
                                                            onClick={() => selectAction(action)}
                                                        >
                                                            <span>
                                                                <strong>{action.title}</strong>
                                                                <small>
                                                                    {[
                                                                        action.revertPaths
                                                                            ? action.changedFields
                                                                                  .map(({ label }) => label)
                                                                                  .join(', ')
                                                                            : sectionDescriptions[section],
                                                                        action.platformLabel,
                                                                        action.groupLabel &&
                                                                            `Группа: ${action.groupLabel}`,
                                                                    ]
                                                                        .filter(Boolean)
                                                                        .join(' · ')}
                                                                </small>
                                                            </span>
                                                            <small>
                                                                {action.actorLabel} · {formattedDate(action.changedAt)}
                                                            </small>
                                                        </ItemButton>
                                                    )}
                                                </VirtualJournalRows>
                                            </ChangeGroup>
                                        ))}
                                </ReleaseSection>
                            )}
                        </Form>
                    )}
                    {journal.stale && <JournalRefreshNotice onRefresh={journal.reload} />}
                    {journal.pageError && <Status role="alert">{journal.pageError}</Status>}
                    {!publicRead && !journal.stale && journal.actionPage?.nextCursor && (
                        <LoadMoreButton
                            type="button"
                            disabled={journal.loadingMore}
                            onClick={() => void journal.loadMore()}
                        >
                            {journal.loadingMore ? 'Загрузка…' : 'Загрузить ещё'}
                        </LoadMoreButton>
                    )}
                </CenterBody>
            </Center>
            {selectedHistoryAction ? (
                <JournalDetails
                    action={selectedHistoryAction}
                    presentation={{ ...journal, components, readOnly: true }}
                    context={historicalContext}
                    onReload={journal.reloadChecked}
                    snapshotState={{ stale: journal.stale, onStale: journal.notifyChanged, version: journal.changeVersion }}
                    allowSourceNavigation={false}
                    onClose={() => setSelectedHistoryActionKey(undefined)}
                />
            ) : !publicRead ? (
                <Inspector aria-label="Публикация дизайн-системы">
                    <InspectorHeader>
                        <strong>
                            {selectedVersionId
                                ? selectedVersion
                                    ? `Версия ${selectedVersion.version}`
                                    : 'Версия не найдена'
                                : 'Черновик публикации'}
                        </strong>
                        <span>
                            {selectedVersionId
                                ? 'Только для чтения'
                                : `v${version} · ${canPublish ? 'готово к публикации' : 'подготовка'}`}
                        </span>
                        <small>
                            {selectedVersion
                                ? formattedDate(selectedVersion.publishedAt)
                                : changeCount(journal.total ?? journal.actions.length)}
                        </small>
                    </InspectorHeader>
                    <InspectorBody>
                        <InspectorSection>
                            <h2>Состояние</h2>
                            <InspectorRow>
                                <span>Текущая версия</span>
                                <strong>{latestVersion ? `v${latestVersion.version}` : 'Не опубликована'}</strong>
                            </InspectorRow>
                            <InspectorRow>
                                <span>Режим</span>
                                <strong>{selectedVersionId ? 'Просмотр' : 'Черновик'}</strong>
                            </InspectorRow>
                            <InspectorRow>
                                <span>Изменения</span>
                                <strong>{journal.total ?? journal.actions.length}</strong>
                            </InspectorRow>
                            <InspectorRow>
                                <span>Совместимость</span>
                                <strong role="status">
                                    <CompatibilityHint message={compatibilitySummary.message}>
                                        {compatibilitySummary.label}
                                    </CompatibilityHint>
                                </strong>
                            </InspectorRow>
                        </InspectorSection>
                        <InspectorSection>
                            <h2>{selectedVersionId ? 'Версия' : 'После публикации'}</h2>
                            <p>
                                {selectedVersionId
                                    ? 'Выбор здесь меняет только историю. Чтобы открыть версию в редакторе, выберите её в верхней панели.'
                                    : 'Версия станет доступна только для чтения, а активный журнал начнётся заново.'}
                            </p>
                        </InspectorSection>
                        {publicationResult && <Status role="status">{publicationResult}</Status>}
                    </InspectorBody>
                    {!selectedVersionId && !readOnly && (
                        <InspectorFooter>
                            <SecondaryButton
                                type="button"
                                onClick={() => navigate({ pathname: '../changes', search: searchParams.toString() })}
                            >
                                Открыть изменения
                            </SecondaryButton>
                            {checkedCompatibility && checkedCompatibility.blockingCount > 0 ? (
                                <section
                                    className="release-validation"
                                    aria-label={validationLabel(checkedCompatibility.blockingCount)}
                                >
                                    <Button
                                        type="button"
                                        className="release-validation-button"
                                        onClick={() => {
                                            const query = new URLSearchParams();
                                            navigate(`../validation?${query}`);
                                        }}
                                    >
                                        {validationLabel(checkedCompatibility.blockingCount)}
                                    </Button>
                                </section>
                            ) : (
                                <>
                                    {compatibility.error ? (
                                        <p role="alert">
                                            Проверка недоступна.{' '}
                                            <button type="button" onClick={compatibility.reload}>
                                                Повторить
                                            </button>
                                        </p>
                                    ) : (
                                        !compatibility.report && <p role="status">Проверяем совместимость…</p>
                                    )}
                                    <Button type="submit" form="version-publication-form" disabled={!canPublish}>
                                        {publishing ? 'Публикуем…' : 'Опубликовать версию'}
                                    </Button>
                                </>
                            )}
                        </InspectorFooter>
                    )}
                </Inspector>
            ) : null}
        </Page>
    );
};
