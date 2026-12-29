import type { TenantTokenValueDto, TenantTokenValueInputDto } from '../api/editorContracts';
import {
    COLOR_MODES,
    COLOR_STATES,
    hasStateFormula,
    parseMemberName,
    readPaint,
    type ColorMode,
    type ColorState,
    type ColorTokenValueItem,
} from '../modules/colorTokens';
import {
    parsePaletteReference,
    resolveStepInGroup,
    type PaletteContext,
    type PaletteLink,
    type PaletteLinksQuery,
    type PaletteRampRef,
    type PaletteTokenRef,
    type ThemePalette,
} from '../modules/palette';

/** Область пересчёта: растяжка группы, ступень для `updateStep`, связи удаляемого слота до удаления с заменой. */
export interface RampStatesScope {
    groupId: string;
    slot: PaletteRampRef;
    step?: number;
    previousLinks?: PaletteLink[];
}

export interface RampStatesDeps {
    links: (context: PaletteContext, query: PaletteLinksQuery) => Promise<PaletteLink[]>;
    /** Сохранённые на сервере цветовые токены темы. */
    tokens: () => PaletteTokenRef[];
    /** У сохранённого токена есть запись черновика клиента: его значения в редакторе не серверные. */
    drafted: (tokenId: string) => boolean;
    /** Значения выбранных токенов открытой темы с разрешёнными по её палитре цветами. */
    readValues: (tokenIds: string[]) => Promise<TenantTokenValueDto[]>;
    /** Значения состояния [state] члена [member] от значений основы [values], как при правке токена в редакторе. */
    stateValues: (
        member: string,
        state: ColorState,
        values: TenantTokenValueDto[],
        tokenId: string,
    ) => ColorTokenValueItem[];
    save: (values: TenantTokenValueInputDto[], editRevision: number) => Promise<{ editRevision: number }>;
}

export interface RampStatesResult {
    saved: number;
    editRevision: number | null;
}

type Platform = NonNullable<TenantTokenValueDto['platform']>;

const single = (value: unknown) => (Array.isArray(value) && value.length === 1 ? value[0] : value);

/** HEX в форме хранения: верхний регистр, без непрозрачного альфа-канала `FF`. */
const storedHex = (value: unknown) =>
    typeof value === 'string'
        ? value
              .trim()
              .toUpperCase()
              .replace(/^(#[0-9A-F]{6})FF$/, '$1')
        : value;

/** `#RRGGBB` цвета без альфа-канала или `undefined`, если значение не HEX. */
const rgb = (value: unknown) => /^#[0-9A-F]{6}/.exec(String(storedHex(single(value))))?.[0];

const isMode = (mode: string | null): mode is ColorMode => COLOR_MODES.includes(mode as ColorMode);

/** Основы: токен → режим → платформа → цвет ступени до операции. */
type Bases = Map<string, Map<ColorMode, Map<string, string>>>;

interface StateFamily {
    tokenId: string;
    name: string;
    state: ColorState;
    target: PaletteTokenRef;
    formulaOwner?: PaletteTokenRef;
}

/** Основа пересчитывается: сохранённый токен без записи черновика (токенов черновика нет среди [tokens]), не состояние. */
const isRecomputedBase = (link: PaletteLink, token: PaletteTokenRef | undefined, deps: RampStatesDeps) => {
    const parsed = token && !deps.drafted(link.tokenId) ? parseMemberName(token.name) : null;
    return Boolean(parsed && !parsed.state && hasStateFormula(parsed.group) && isMode(link.mode));
};

const collectBases = (
    links: PaletteLink[],
    scope: RampStatesScope,
    before: ThemePalette,
    byId: Map<string, PaletteTokenRef>,
    deps: RampStatesDeps,
): Bases => {
    const bases: Bases = new Map();
    for (const link of links) {
        if (!isRecomputedBase(link, byId.get(link.tokenId), deps)) continue;
        if (scope.step !== undefined && link.step !== scope.step) continue;
        const hex = rgb(resolveStepInGroup(before, link.groupId, { ...scope.slot, step: link.step }));
        if (!hex) continue;
        const modes = bases.get(link.tokenId) ?? new Map<ColorMode, Map<string, string>>();
        const platforms = modes.get(link.mode as ColorMode) ?? new Map<string, string>();
        link.platforms.forEach((platform) => platforms.set(platform, hex));
        modes.set(link.mode as ColorMode, platforms);
        bases.set(link.tokenId, modes);
    }
    return bases;
};

/** Существующие состояния основ и члены `default` этих состояний, по которым определяется, считаются ли они формулой. */
const stateFamilies = (bases: Bases, byId: Map<string, PaletteTokenRef>, byName: Map<string, PaletteTokenRef>) =>
    [...bases.keys()].flatMap((tokenId) => {
        const name = byId.get(tokenId)!.name;
        const parsed = parseMemberName(name)!;
        return COLOR_STATES.flatMap((state): StateFamily[] => {
            const target = byName.get(`${name}-${state}`);
            const formulaOwner = byName.get(`${parsed.group}.default.${parsed.name}-${state}`);
            return target ? [{ tokenId, name, state, target, formulaOwner }] : [];
        });
    });

const rowAt = (rows: TenantTokenValueDto[], platform: Platform, mode: ColorMode) =>
    rows.find((value) => value.platform === platform && value.mode === mode);

/** Платформы режима, у которых цвет ссылки основы изменился; основа-градиент не пересчитывается. */
const changedPlatforms = (baseRows: TenantTokenValueDto[], mode: ColorMode, platforms: Map<string, string>) => {
    const web = rowAt(baseRows, 'web', mode);
    if (!web || readPaint(single(web.value), 'web')?.kind !== 'color') return new Set<string>();
    return new Set(
        [...platforms]
            .filter(([platform, beforeHex]) => {
                const row = rowAt(baseRows, platform as Platform, mode);
                if (!row || !parsePaletteReference(row.paletteRef ?? row.sourceValue ?? row.value)) return false;
                return rgb(row.value) !== beforeHex;
            })
            .map(([platform]) => platform),
    );
};

/** Значение платформы пересчитывается, если изменилась её основа, а у построенного из web — основа web. */
const affected = (item: ColorTokenValueItem, changed: Set<string>, baseRows: TenantTokenValueDto[]) => {
    if (changed.has(item.platform)) return true;
    if (item.platform === 'web') return false;
    return changed.has('web') && rowAt(baseRows, item.platform, item.mode)?.overridden !== true;
};

const stateChanges = (
    family: StateFamily,
    rowsOf: (tokenId: string) => TenantTokenValueDto[],
    modes: Map<ColorMode, Map<string, string>>,
    deps: RampStatesDeps,
): TenantTokenValueInputDto[] => {
    // Формула выключена: значение подгруппы `default` состояния отмечено `detached`.
    if (family.formulaOwner && rowsOf(family.formulaOwner.id).some((value) => value.detached === true)) return [];
    // Значения в редакторе берутся из записи черновика: состояние и признак его формулы не серверные.
    if (deps.drafted(family.target.id) || (family.formulaOwner && deps.drafted(family.formulaOwner.id))) return [];
    const baseRows = rowsOf(family.tokenId);
    const changed = new Map([...modes].map(([mode, platforms]) => [mode, changedPlatforms(baseRows, mode, platforms)]));
    if (![...changed.values()].some((platforms) => platforms.size)) return [];
    const targetRows = rowsOf(family.target.id);
    return deps.stateValues(family.name, family.state, baseRows, family.tokenId).flatMap((item) => {
        const platforms = changed.get(item.mode);
        const current = rowAt(targetRows, item.platform, item.mode);
        if (!platforms || !current || !affected(item, platforms, baseRows)) return [];
        const next = ([] as unknown[]).concat(item.value).map(storedHex);
        // Для цвета нет правила таблицы: существующее значение состояния сохраняется.
        if (next.includes(undefined)) return [];
        const previous = ([] as unknown[]).concat(current.sourceValue ?? current.value).map(storedHex);
        if (JSON.stringify(next) === JSON.stringify(previous)) return [];
        return [
            {
                tokenId: family.target.id,
                platform: item.platform,
                mode: item.mode,
                paletteId: null,
                value: next,
                baseRevision: current.editRevision ?? 0,
            },
        ];
    });
};

const NOTHING: RampStatesResult = { saved: 0, editRevision: null };

/**
 * Пересчитывает по формуле состояния значений, чья основа ссылается на изменённую растяжку группы и чей цвет основы
 * изменился: цвет до операции — по палитре [before], после — разрешённый сервером. Состояния с выключенной формулой
 * (значение подгруппы `default` отмечено `detached`), основы-градиенты, токены черновика и токены-состояния со своей
 * ссылкой не трогаются. Изменения сохраняются одним запросом; пустой набор запроса не отправляет.
 */
export const recomputeRampStates = async (
    context: PaletteContext,
    scope: RampStatesScope,
    before: ThemePalette,
    editRevision: number,
    deps: RampStatesDeps,
): Promise<RampStatesResult> => {
    const { groupId, slot, step } = scope;
    const links = scope.previousLinks ?? (await deps.links(context, { groupId, slot, step }));
    const tokens = deps.tokens();
    const byId = new Map(tokens.map((token) => [token.id, token]));
    const byName = new Map(tokens.map((token) => [token.name, token]));
    const bases = collectBases(links, scope, before, byId, deps);
    const families = stateFamilies(bases, byId, byName);
    if (!families.length) return NOTHING;
    const ids = new Set(
        families.flatMap((family) => [family.tokenId, family.target.id, family.formulaOwner?.id ?? []].flat()),
    );
    const values = await deps.readValues([...ids]);
    const rowsOf = (tokenId: string) => values.filter((value) => value.tokenId === tokenId);
    const changes = families.flatMap((family) => stateChanges(family, rowsOf, bases.get(family.tokenId)!, deps));
    if (!changes.length) return NOTHING;
    const saved = await deps.save(changes, editRevision);
    return { saved: changes.length, editRevision: saved.editRevision };
};
