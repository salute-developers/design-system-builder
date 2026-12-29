import type {
    ColorTokenEditOrigin,
    ColorTokenStructure,
} from '../../modules/colorTokens/application/colorTokenRepository';
import { getDraftAutosaveRevision, setDraftAutosaveActivity } from '../../api/draftAutosaveActivity';
import {
    acceptTokenValueDetached,
    acceptTokenValueOverridden,
    observeSubjectAddresses,
    tokenValueDetached,
    tokenValueOverridden,
} from '../../api/subjectRevisions';
import { authService } from '../../api/authService';
import { saveTokenEnabled } from '../../api/tokenEnabled';
import { getAdditionalColorValues } from '../../utils/color';
import { storedTokenValue } from '../../api/confirmedTokenValues';
import { normalizedColorValue } from '../../api/colorValue';
import type { TenantTokenValueDto } from '../../api/editorContracts';
import { tokenRepository } from '../../api/tokenRepository';
import { themesApi } from '../../modules/themes/data/themesApi';
import { invalidateQueryCache } from '../../shared/data/useLoad';
import {
    AndroidColor,
    AndroidGradient,
    ColorToken,
    GradientToken,
    IOSColor,
    IOSGradient,
    WebColor,
    WebGradient,
} from '../../controllers';
import type { DesignSystem, Theme, Token } from '../../controllers';
import {
    COLOR_CONTEXTS,
    COLOR_MODES,
    COLOR_STATES,
    ColorTokenOperationError,
    NATIVE_PLATFORMS,
    camelTokenName,
    contextSubgroup,
    createColorTokenAutosave,
    createHttpColorTokenRepository,
    createHttpTokenGroupRepository,
    deriveNative,
    familyCreateMembers,
    familyTokens,
    familyUpdate,
    fieldsInheritingFrom,
    findColorToken,
    hasStateFormula,
    inheritedMode,
    isColorString,
    keyOfId,
    legacyDraftFamilies,
    newTokenMembers,
    parseMemberName,
    readPaint,
    stopOpacity,
    tokenId,
    valueKind,
    webLayers,
    wireValue,
    withStopOpacity,
    writePaint,
    type ColorContext,
    type ColorMode,
    type ColorState,
    type ColorTokenAutosave,
    type ColorTokenContext,
    type ColorTokenFamilyDto,
    type ColorTokenKey,
    type ColorTokenRepository,
    type ColorTokenStateTenantValues,
    type ColorTokenValueItem,
    type ColorTokenType,
    type ColorTokenView,
    type NativePlatform,
    type Paint,
    type PaintPlatform,
    type PlacedDefinition,
    type StateValue,
    type StopColorResolver,
    type TokenDefinitions,
    type TokenGroupDto,
    type TokenGroupRepository,
    type TokenPlacement,
    type UpdateTokenGroupInput,
} from '../../modules/colorTokens';
import { restorePaletteColor } from '../../palette/activePalette';
import { draftEntriesOfTypes, removeDraftEntries } from '../../utils/designSystemDraft';

export { keyOfId };

/** Поле значения: `light`, `dark` или `<context>-<mode>`. */
export type FieldId = ColorMode | `${ColorContext}-${ColorMode}`;

export const parseField = (field: FieldId): { context: ColorContext | null; mode: ColorMode } => {
    const [first, second] = field.split('-') as [string, string | undefined];
    return second
        ? { context: first as ColorContext, mode: second as ColorMode }
        : { context: null, mode: first as ColorMode };
};

const PLATFORMS = ['web', 'ios', 'android'] as const;

/** `#RRGGBB` из HEX любой длины без альфа-канала. */
export const rgbHex = (value: string) => {
    const digits = value.trim().replace('#', '');
    const full = digits.length <= 4 ? [...digits.slice(0, 3)].map((c) => c + c).join('') : digits.slice(0, 6);
    return `#${full.toUpperCase()}`;
};

const camel = camelTokenName;

/** Значения состояний нового токена: тот же расчёт, что при правке существующего. */
export const stateValue: StateValue = (value, group, subgroup, mode, state) => {
    // Состояния градиента получают то же значение.
    if (valueKind(webLayers(value)) === 'gradient') return value;
    // Без формулы или без правила для цвета новое состояние получает значение токена.
    return getAdditionalColorValues(value, mode, group, subgroup)?.[state] ?? value;
};

/** Цвет стопа в HEX по палитре темы: для цвета шва Conic на Android и нового стопа. */
export const stopResolver =
    (tokenName: string): StopColorResolver =>
    (color) => {
        if (color.startsWith('#')) return color;
        const resolved = restorePaletteColor(color, -1, tokenName);
        return /^#[0-9a-f]{6,8}$/i.test(resolved) ? resolved : null;
    };

/**
 * Хранимое значение из ввода: градиент — массив слоёв; цвет — в форме редактора: ссылка — `[type.shade.step][o]`
 * с прозрачностью до сотых, HEX — `#RRGGBB` с альфой, если она меньше 1. Не цвет возвращается как есть.
 */
const webValue = (value: string): unknown => {
    const layers = webLayers(value);
    const trimmed = value.trim();
    if (valueKind(layers) === 'gradient') return layers;
    if (!isColorString(trimmed)) return trimmed;
    return withStopOpacity(trimmed, Math.round(stopOpacity(trimmed) * 100) / 100);
};

/** Хранимое значение в форме экрана. */
const screenValue = (value: unknown, type: string) => {
    const stored = storedTokenValue(type as never, value);
    return type === 'color' ? normalizedColorValue(stored) : stored;
};

/** Значение определения в теме без режима в форме экрана: ссылка палитры, иначе хранимое значение. */
const dtoValue = (value: TenantTokenValueDto, type: string) =>
    value.paletteRef ?? screenValue(value.sourceValue ?? value.value, type);

/** Значения члена токена одного режима для расчёта состояний. */
export interface StateBaseValues {
    web: unknown;
    native: Record<NativePlatform, unknown>;
    own: Record<NativePlatform, boolean>;
    /**
     * Цвета платформ, разрешённые по палитре своей темы: формула другой темы считается от них, а не от ссылки,
     * которую палитра открытой темы разрешила бы в другой цвет. Без них ссылки разрешает открытая тема.
     */
    resolved?: Partial<Record<PaintPlatform, unknown>>;
}

/**
 * Значения члена токена режима [mode] из прочитанных значений темы: хранимые значения, цвета, разрешённые сервером
 * по палитре темы, и признаки своего значения. `undefined`, если у режима нет web-значения.
 */
export const stateBaseFromValues = (
    values: TenantTokenValueDto[],
    tokenId: string,
    type: string,
    mode: ColorMode,
): StateBaseValues | undefined => {
    const at = (platform: PaintPlatform) =>
        values.find((value) => value.tokenId === tokenId && value.platform === platform && value.mode === mode);
    const web = at('web');
    if (!web) return undefined;
    return {
        resolved: Object.fromEntries(
            PLATFORMS.map((platform) => [platform, at(platform) && screenValue(at(platform)!.value, type)]),
        ),
        web: dtoValue(web, type),
        native: Object.fromEntries(
            NATIVE_PLATFORMS.map((platform) => {
                const value = at(platform);
                return [platform, value ? dtoValue(value, type) : deriveNative(dtoValue(web, type), platform)];
            }),
        ) as Record<NativePlatform, unknown>,
        own: Object.fromEntries(
            NATIVE_PLATFORMS.map((platform) => [platform, at(platform)?.overridden === true]),
        ) as Record<NativePlatform, boolean>,
    };
};

/**
 * Значения члена состояния [state] по значениям члена токена [base] темы: формула для `-hover` и `-active` групп с
 * формулой, иначе копия значений платформ с признаками своего значения. Режимы без значений [base] пропускаются.
 * Без правила для цвета создание ([missing] `base`) берёт значение токена, пересчёт (`keep`) даёт `undefined`:
 * существующее значение состояния сохраняется.
 */
export const stateItems = (
    member: string,
    state: ColorState,
    base: (mode: ColorMode) => StateBaseValues | undefined,
    missing: 'base' | 'keep' = 'base',
): ColorTokenValueItem[] => {
    const parsed = parseMemberName(member);
    if (!parsed) return [];
    const formula = hasStateFormula(parsed.group);
    return COLOR_MODES.flatMap((mode) => {
        const source = base(mode);
        if (!source) return [];
        const derive = (value: unknown, platform: PaintPlatform) => {
            const current = readPaint(source.resolved?.[platform] ?? value, platform);
            if (!formula || current?.kind !== 'color') return value;
            const next = getAdditionalColorValues(current.color, mode, parsed.group, parsed.subgroup, member)?.[state];
            // Без правила для цвета новое состояние получает значение токена, как у группы без формулы.
            return next ?? (missing === 'keep' ? undefined : value);
        };
        const web = derive(source.web, 'web');
        const natives = NATIVE_PLATFORMS.map((platform) => {
            const value = source.own[platform]
                ? derive(source.native[platform], platform)
                : formula && web !== undefined
                  ? deriveNative(web, platform, stopResolver(`${mode}.${member}-${state}`))
                  : formula
                    ? undefined
                    : source.native[platform];
            return { platform, mode, paletteId: null, value: wireValue(value), overridden: source.own[platform] };
        });
        return [
            { platform: 'web' as const, mode, paletteId: null, value: wireValue(web), overridden: false },
            ...natives,
        ].map((item) => ({ ...item, detached: false }));
    });
};

/** Сессия цветовых токенов темы: живёт дольше экрана, чтобы пережить перезагрузку темы после конфликта. */
export interface ColorTokenSession {
    context: ColorTokenContext;
    autosave: ColorTokenAutosave;
    definitions: TokenDefinitions;
    theme: Theme | null;
    designSystem: DesignSystem | null;
    /** Конфликт ревизии, после которого тема перезагружена; сбрасывается «Повторить». */
    conflict: ColorTokenOperationError | null;
    /** Значения несохранённых определений на момент перезагрузки темы: имя → значения платформ. */
    overlay: Map<string, { values: Record<string, unknown> }> | null;
    /** Имена определений из последней загрузки темы: определения, пропавшие из новой загрузки, удаляются. */
    loadedNames: Set<string>;
    /**
     * Определения (имя с режимом), изменённые на этом экране и ещё не сохранённые, по ключу токена. После
     * перезагрузки темы накладываются только они: правки того же токена из другого места не затираются.
     */
    edited: Map<string, Set<string>>;
    /** Исходные поля текущего сохранения, отдельно от пересчитанных участников. */
    editOrigins: Map<string, Map<string, ColorTokenEditOrigin>>;
    /**
     * Признаки своего значения платформы, заданные на экране и ещё не подтверждённые сервером: `<имя с
     * режимом>:<платформа>` → признак. Подтверждённые признаки берутся из прочитанного состояния.
     */
    overrides: Map<string, boolean>;
    /** Несохранённые признаки разорванной связи подтем по имени определения в теме. */
    detachments: Map<string, boolean>;
    /** Группы и подгруппы токенов дизайн-системы. */
    groups: TokenGroupDto[];
    /** Место определения (имя без режима) в группах и признак публикации. */
    placements: Map<string, TokenPlacement>;
    reload: () => void;
    listeners: Set<() => void>;
}

const sessions = new Map<string, ColorTokenSession>();
const confirmedValues = new WeakMap<ColorTokenSession, Map<string, string>>();
const structureReads = new WeakMap<ColorTokenSession, { sync: boolean }>();
const clearSessions = () => {
    sessions.forEach((session) => {
        session.autosave.dispose();
        setDraftAutosaveActivity(session.context, 'color-tokens', null);
    });
    sessions.clear();
};
authService.onSessionReset(clearSessions);
const sessionKey = ({ projectId, designSystemId, tenantId, versionId }: ColorTokenContext) =>
    `${projectId}:${designSystemId}:${tenantId}:${versionId ?? ''}`;

let repository: ColorTokenRepository = createHttpColorTokenRepository();
let groupRepository: TokenGroupRepository = createHttpTokenGroupRepository();

/** Подмена порта операций в тестах. */
export const setColorTokenRepository = (value: ColorTokenRepository, groups?: TokenGroupRepository) => {
    repository = value;
    if (groups) groupRepository = groups;
    clearSessions();
};

export const colorTokenRepository = () => repository;

const notify = (session: ColorTokenSession) => session.listeners.forEach((listener) => listener());

/**
 * Своё ли значение у платформы определения темы [themeName]: неподтверждённый признак экрана, иначе признак из
 * прочитанного или подтверждённого состояния.
 */
/**
 * Признак значения определения в теме [themeName] (`dark.text.default.accent`): несохранённый выбор сессии [local],
 * иначе признак прочитанного или подтверждённого значения [confirmed].
 */
const valueFlag = (
    session: ColorTokenSession,
    themeName: string,
    local: boolean | undefined,
    confirmed: (tokenId: string, mode: string) => boolean,
) => {
    if (local !== undefined) return local;
    const [mode, ...member] = themeName.split('.');
    const definition = session.definitions.get(member.join('.'));
    return definition ? confirmed(definition.id, mode) : false;
};

export const isOverridden = (session: ColorTokenSession, themeName: string, platform: NativePlatform) =>
    valueFlag(session, themeName, session.overrides.get(`${themeName}:${platform}`), (id, mode) =>
        tokenValueOverridden(session.context, id, platform, mode),
    );

/**
 * Связь подтемы или формула состояния явно разорвана: несохранённый выбор сессии или признак `detached` прочитанного
 * значения любой платформы режима. Признак одной платформы, например после отката отдельной записи, тоже считается:
 * иначе правка токена перезаписала бы ручное значение этой платформы.
 */
export const isDetached = (session: ColorTokenSession, themeName: string) =>
    valueFlag(session, themeName, session.detachments.get(themeName), (id, mode) =>
        PLATFORMS.some((platform) => tokenValueDetached(session.context, id, platform, mode)),
    );

/** Значения платформ определения в классе своего типа: при смене типа семейства определение переносится. */
const retyped = (token: Token, type: ColorTokenType): Token => {
    // eslint-disable-next-line @typescript-eslint/no-unused-vars -- тип задаёт класс определения
    const { type: _previous, ...meta } = token.getTokenData();
    const [web, ios, android] = PLATFORMS.map((platform) => token.getValue(platform as never) as never);
    return type === 'gradient'
        ? new GradientToken(meta, {
              web: new WebGradient(web),
              ios: new IOSGradient(ios),
              android: new AndroidGradient(android),
          })
        : new ColorToken(meta, { web: new WebColor(web), ios: new IOSColor(ios), android: new AndroidColor(android) });
};

/**
 * Тип семейства из ответа сервера без перезагрузки: определения темы переносятся в список своего типа со
 * значениями, ключ токена при этом не меняется.
 */
export const adoptFamilyType = (session: ColorTokenSession, key: ColorTokenKey, type: ColorTokenType) => {
    const theme = session.theme;
    if (!theme) return;
    const moved = familyTokens(theme, key).filter((token) => token.getType() !== type);
    moved.forEach((token) => {
        theme.removeToken(token.getName(), token.getType() as ColorTokenType);
        theme.addToken(type, retyped(token, type) as never);
    });
    session.definitions.forEach((definition, name) => {
        const parsed = parseMemberName(name);
        if (parsed?.group === key.group && parsed.name === key.name) definition.type = type;
    });
};

/** Сессия темы; создаётся при первом открытии раздела и переиспользуется до смены темы. */
export const colorTokenSession = (context: ColorTokenContext): ColorTokenSession => {
    const key = sessionKey(context);
    const existing = sessions.get(key);
    if (existing) return existing;
    const session: ColorTokenSession = {
        context,
        definitions: new Map(),
        theme: null,
        designSystem: null,
        conflict: null,
        overlay: null,
        loadedNames: new Set(),
        edited: new Map(),
        editOrigins: new Map(),
        overrides: new Map(),
        detachments: new Map(),
        groups: [],
        placements: new Map(),
        reload: () => undefined,
        listeners: new Set(),
        autosave: undefined as unknown as ColorTokenAutosave,
    };
    session.autosave = createColorTokenAutosave({
        repository: {
            create: (...args) => repository.create(...args),
            updateValues: (...args) => repository.updateValues(...args),
            delete: (...args) => repository.delete(...args),
            move: (...args) => repository.move(...args),
            addState: (...args) => repository.addState(...args),
            deleteState: (...args) => repository.deleteState(...args),
            describe: (...args) => repository.describe(...args),
        },
        context,
        revision: {
            get: () => session.designSystem?.getParameters()?.editRevision ?? 0,
            set: (value) => {
                const parameters = session.designSystem?.getParameters();
                if (parameters) parameters.editRevision = value;
            },
        },
        onChange: () => {
            setDraftAutosaveActivity(context, 'color-tokens', session.autosave.overall().state);
            const unsaved = new Set(session.autosave.unsavedKeys());
            [...session.edited.keys()].forEach((key) => unsaved.has(key) || session.edited.delete(key));
            [...session.editOrigins.keys()].forEach((key) => unsaved.has(key) || session.editOrigins.delete(key));
            notify(session);
        },
        onConfirmed: (payload, result) => {
            const confirmed = confirmedValues.get(session) ?? new Map<string, string>();
            const names = new Map([...session.definitions].map(([name, definition]) => [definition.id, name]));
            payload.update.members.forEach((member) =>
                member.values.forEach((value) => {
                    const name = names.get(member.tokenId);
                    if (name) confirmed.set(`${value.mode}.${name}:${value.platform}`, JSON.stringify(value.value));
                    const detached = value.detached === true;
                    acceptTokenValueDetached(context, member.tokenId, value.platform, value.mode, detached);
                    if (name && session.detachments.get(`${value.mode}.${name}`) === detached)
                        session.detachments.delete(`${value.mode}.${name}`);
                    if (value.platform === 'web') return;
                    const overridden = value.overridden === true;
                    acceptTokenValueOverridden(context, member.tokenId, value.platform, value.mode, overridden);
                    // Признак подтверждён: дальше он читается из подтверждённого состояния, если его не меняли снова.
                    const local = name ? `${value.mode}.${name}:${value.platform}` : null;
                    if (local && session.overrides.get(local) === overridden) session.overrides.delete(local);
                }),
            );
            confirmedValues.set(session, confirmed);
            const name = names.get(payload.tokenId);
            const parsed = name ? parseMemberName(name) : null;
            if (parsed) {
                const pending = session.editOrigins.get(tokenId(parsed));
                for (const origin of payload.update.origins ?? []) {
                    const address = `${origin.tokenId}:${origin.platform}:${origin.mode}`;
                    if (pending?.get(address) === origin) pending.delete(address);
                }
            }
            if (result.type && parsed)
                adoptFamilyType(session, { group: parsed.group, name: parsed.name }, result.type);
        },
        onConflict: (error) => {
            // Тема изменена в другом месте: несохранённые значения запоминаются, тема перечитывается, повторная
            // отправка — только по «Повторить».
            session.conflict = error;
            session.overlay = captureUnsaved(session);
            notify(session);
            session.reload();
        },
    });
    sessions.set(key, session);
    return session;
};

/** Места определений из ответа сервера: имя без режима → группа, позиция и признак публикации. */
export const setPlacements = (session: ColorTokenSession, definitions: Array<{ name: string } & TokenPlacement>) => {
    session.placements = new Map(
        definitions.map(({ name, groupId, position, publishedIn }) => [name, { groupId, position, publishedIn }]),
    );
};

/**
 * Приводит тему к определениям сервера по идентификаторам: переименованные определения получают новые имена,
 * удалённые уходят из темы. Значения тем не перечитываются.
 */
const syncTheme = (session: ColorTokenSession, definitions: PlacedDefinition[]) => {
    const theme = session.theme;
    const byId = new Map(definitions.map((definition) => [definition.id, definition]));
    for (const [name, definition] of [...session.definitions]) {
        const next = byId.get(definition.id);
        for (const mode of COLOR_MODES) {
            const token = theme ? findColorToken(theme, `${mode}.${name}`) : undefined;
            if (!token) continue;
            if (!next) {
                theme?.removeToken(token.getName(), token.getType() as ColorTokenType);
                continue;
            }
            if (next.name === name) continue;
            const renamed = `${mode}.${next.name}`;
            const parsed = parseMemberName(renamed);
            // Неподтверждённые признаки своего значения переходят к новому имени вместе с определением.
            for (const platform of NATIVE_PLATFORMS) {
                const local = session.overrides.get(`${token.getName()}:${platform}`);
                if (local === undefined) continue;
                session.overrides.delete(`${token.getName()}:${platform}`);
                session.overrides.set(`${renamed}:${platform}`, local);
            }
            token.setName(renamed);
            token.setTags(renamed.split('.'));
            if (parsed && parsed.subgroup === 'default' && !parsed.state)
                token.setDisplayName(camel({ group: parsed.group, name: parsed.name }));
            else if (token.getDisplayName() === `${mode}.${name}`) token.setDisplayName(renamed);
        }
    }
    session.definitions = new Map(
        definitions
            .filter((definition) => definition.type === 'color' || definition.type === 'gradient')
            .map((definition) => [definition.name, { id: definition.id, type: definition.type }]),
    );
    session.loadedNames = new Set(session.definitions.keys());
};

/** Перечитывает группы и места определений; после операций над структурой приводит к ним тему. */
export const refreshStructure = async (
    session: ColorTokenSession,
    sync = false,
    confirmation?: ColorTokenStructure,
) => {
    if (confirmation) {
        const removed = new Set(confirmation.removedTokenIds);
        const replaced = new Map(confirmation.definitions.map((definition) => [definition.id, definition]));
        const placements = new Map(confirmation.placements.map((value) => [value.id, value]));
        const definitions: PlacedDefinition[] = [...session.definitions]
            .filter(([, value]) => !removed.has(value.id) && !replaced.has(value.id))
            .map(([name, value]) => ({
                name,
                ...value,
                groupId: null,
                position: 0,
                publishedIn: null,
                ...session.placements.get(name),
                ...placements.get(value.id),
            }));
        definitions.push(
            ...confirmation.definitions.map((definition) => ({
                ...definition,
                publishedIn:
                    session.placements.get(
                        [...session.definitions].find(([, value]) => value.id === definition.id)?.[0] ?? '',
                    )?.publishedIn ?? null,
            })),
        );
        if (sync) syncTheme(session, definitions);
        setPlacements(session, definitions);
        notify(session);
        return;
    }
    const previous = structureReads.get(session);
    const read = { sync: sync || previous?.sync === true };
    structureReads.set(session, read);
    while (structureReads.get(session) === read && sessions.get(sessionKey(session.context)) === session) {
        // Здесь перечитывается структура, не значения: чужая неуспешная очередь
        // не должна превращать уже выполненную команду в ошибку обновления дерева.
        const revision = getDraftAutosaveRevision(session.context);
        // Сначала группы: их инициализация может разложить определения по группам.
        const groups = await groupRepository.list(session.context);
        const definitions = await groupRepository.definitions(session.context);
        if (structureReads.get(session) !== read || sessions.get(sessionKey(session.context)) !== session) return;
        if (getDraftAutosaveRevision(session.context) !== revision) continue;
        if (read.sync) syncTheme(session, definitions);
        adoptGroups(session, groups);
        setPlacements(session, definitions);
        read.sync = false;
        notify(session);
        return;
    }
};

export const adoptGroups = (session: ColorTokenSession, groups: TokenGroupDto[]) => {
    session.groups = groups;
    observeSubjectAddresses(
        session.context,
        'token-group',
        Object.fromEntries(groups.map((group) => [group.id, group.editRevision ?? 0])),
    );
};

/** Значения определений токенов с несохранёнными правками: имя с режимом → значения платформ. */
const captureUnsaved = (session: ColorTokenSession) => {
    const overlay: NonNullable<ColorTokenSession['overlay']> = new Map();
    const theme = session.theme;
    if (!theme) return overlay;
    for (const id of session.autosave.unsavedKeys()) {
        const key = keyOfId(id);
        if (!key) continue;
        const edited = session.edited.get(id);
        // Накладываются только определения, изменённые на экране: правка и пересчёт формулой отмечают каждое
        // определение. Ручное состояние, которое правка токена не меняла, берётся из новой загрузки.
        for (const token of familyTokens(theme, key)) {
            if (edited && !edited.has(token.getName())) continue;
            overlay.set(token.getName(), {
                values: Object.fromEntries(PLATFORMS.map((platform) => [platform, token.getValue(platform as never)])),
            });
        }
    }
    return overlay;
};

/** Наложение несохранённых значений на перезагруженную тему. */
export const applyOverlay = (session: ColorTokenSession, theme: Theme) => {
    if (!session.overlay) return;
    for (const [name, { values }] of session.overlay) {
        const token = findColorToken(theme, name);
        if (!token) continue;
        Object.entries(values).forEach(([platform, value]) => token.setValue(platform as never, value as never));
    }
    session.overlay = null;
};

/**
 * Новая тема сессии. Любая перезагрузка темы (конфликт, смена темы и возврат, отброшенный черновик) не теряет
 * несохранённые правки: их значения снимаются со старой темы и накладываются на новую.
 */
export const adoptTheme = (session: ColorTokenSession, theme: Theme) => {
    if (session.theme === theme) return;
    if (session.theme && !session.overlay && session.autosave.hasUnsaved()) session.overlay = captureUnsaved(session);
    session.theme = theme;
    const confirmed = new Map<string, string>();
    for (const type of ['color', 'gradient'] as const)
        for (const token of theme.getTokens(type))
            for (const platform of PLATFORMS) {
                const value = token.getValue(platform as never);
                confirmed.set(`${token.getName()}:${platform}`, JSON.stringify(Array.isArray(value) ? value : [value]));
            }
    confirmedValues.set(session, confirmed);
    applyOverlay(session, theme);
};

/** Отображаемое имя токена из черновика: имя определения Light, если оно задано, иначе имя по ключу. */
const draftDisplayName = (theme: Theme, key: ColorTokenKey) => {
    const name = `light.${key.group}.default.${key.name}`;
    const displayName = findColorToken(theme, name)?.getDisplayName();
    return displayName && displayName !== name ? displayName : camel(key);
};

/** Значения платформ определения: web и свои значения iOS и Android (без построенных из web). */
interface MemberPaint {
    web: unknown;
    own: Partial<Record<NativePlatform, unknown>>;
}

/** Редактор цветовых токенов открытой темы: правки меняют `Theme` и ставятся в очередь автосохранения. */
export const createColorTokenEditor = (session: ColorTokenSession) => {
    const theme = () => {
        if (!session.theme || !session.designSystem) throw new Error('Тема не загружена');
        return { theme: session.theme, designSystem: session.designSystem };
    };

    const schedule = (key: ColorTokenKey, restoreLegacy = false) =>
        session.autosave.schedule(tokenId(key), () => {
            if (!session.theme || session.context.versionId) return null;
            const payload = familyUpdate(
                session.theme,
                key,
                session.definitions,
                (name, platform) => isOverridden(session, name, platform),
                (name) => isDetached(session, name),
            );
            if (!payload) return null;
            const names = new Map([...session.definitions].map(([name, definition]) => [definition.id, name]));
            const confirmed = confirmedValues.get(session);
            // В очередь идут значения и признаки своего значения, которые отличаются от подтверждённых.
            const members = payload.update.members
                .map((member) => ({
                    ...member,
                    values: member.values.filter(
                        (value) =>
                            restoreLegacy ||
                            confirmed?.get(`${value.mode}.${names.get(member.tokenId)}:${value.platform}`) !==
                                JSON.stringify(value.value) ||
                            (value.platform !== 'web' &&
                                (value.overridden === true) !==
                                    tokenValueOverridden(
                                        session.context,
                                        member.tokenId,
                                        value.platform,
                                        value.mode,
                                    )) ||
                            (value.detached === true) !==
                                tokenValueDetached(session.context, member.tokenId, value.platform, value.mode),
                    ),
                }))
                .filter((member) => member.values.length > 0);
            const origins = [...(session.editOrigins.get(tokenId(key))?.values() ?? [])];
            return members.length ? { tokenId: payload.tokenId, update: { members, origins } } : null;
        });

    const detach = (key: ColorTokenKey, mode: ColorMode, context: ColorContext, state: ColorState | null = null) => {
        const member = memberToken(key, mode, context, state);
        if (member) session.detachments.set(member.getName(), true);
    };

    /** Определение темы режима [mode] и подтемы [context] токена или его состояния [state]. */
    const memberToken = (
        key: ColorTokenKey,
        mode: ColorMode,
        context: ColorContext | null,
        state: ColorState | null = null,
    ) => {
        const subgroup = context ? contextSubgroup(key.group, context) : 'default';
        return findColorToken(theme().theme, `${mode}.${key.group}.${subgroup}.${key.name}${state ? `-${state}` : ''}`);
    };

    /**
     * Состояние считается формулой: формула есть, и значения Light и Dark подгруппы `default` состояния не отмечены
     * `detached`.
     */
    const stateFormula = (key: ColorTokenKey, state: ColorState) =>
        hasStateFormula(key.group) &&
        COLOR_MODES.every((mode) => !isDetached(session, `${mode}.${key.group}.default.${key.name}-${state}`));

    const markOrigin = (key: ColorTokenKey, token: Token, platform: PaintPlatform) => {
        const parsed = parseMemberName(token.getName());
        if (!parsed?.mode) return;
        const name = token.getName().slice(parsed.mode.length + 1);
        const definition = session.definitions.get(name);
        if (!definition) return;
        const origins = session.editOrigins.get(tokenId(key)) ?? new Map<string, ColorTokenEditOrigin>();
        const origin: ColorTokenEditOrigin = { tokenId: definition.id, platform, mode: parsed.mode };
        origins.set(`${origin.tokenId}:${origin.platform}:${origin.mode}`, origin);
        session.editOrigins.set(tokenId(key), origins);
    };

    const markEdited = (key: ColorTokenKey, name: string) => {
        const id = tokenId(key);
        session.edited.set(id, (session.edited.get(id) ?? new Set()).add(name));
    };

    /** Своё значение и web определения. */
    const paintOf = (token: Token): MemberPaint => ({
        web: token.getValue('web' as never),
        own: Object.fromEntries(
            NATIVE_PLATFORMS.filter((platform) => isOverridden(session, token.getName(), platform)).map((platform) => [
                platform,
                token.getValue(platform as never),
            ]),
        ),
    });

    /** Значения платформ определения: свои значения как есть, остальные — построенные из web. */
    const applyPaint = (token: Token, { web, own }: MemberPaint, platforms: readonly PaintPlatform[] = PLATFORMS) => {
        if (platforms.includes('web')) token.setValue('web' as never, web as never);
        for (const platform of NATIVE_PLATFORMS) {
            if (!platforms.includes(platform)) continue;
            const ownValue = own[platform];
            const value = ownValue ?? deriveNative(web, platform, stopResolver(token.getName()));
            token.setValue(platform as never, value as never);
            // Неподтверждённым остаётся только признак, который отличается от прочитанного состояния: без
            // неподтверждённого признака `isOverridden` возвращает прочитанный.
            const flag = ownValue !== undefined;
            const local = `${token.getName()}:${platform}`;
            session.overrides.delete(local);
            if (flag !== isOverridden(session, token.getName(), platform)) session.overrides.set(local, flag);
        }
    };

    /**
     * Значение состояния [state] определения [token] по формуле: у цвета — расчёт редактора от значения платформы, у
     * градиента — то же значение. Без новой web-основы ([webChanged]) состояние сохраняет своё web-значение, и
     * платформы без своей строки строятся из него, а не из основного цвета. Признак своего значения — как у
     * определения.
     */
    const recomputeState = (
        token: Token,
        paint: MemberPaint,
        mode: ColorMode,
        state: ColorState,
        webChanged: boolean,
        platforms: readonly PaintPlatform[] = PLATFORMS,
    ) => {
        const parsed = parseMemberName(token.getName());
        const target = findColorToken(theme().theme, `${token.getName()}-${state}`);
        if (!parsed || parsed.state || !target) return;
        // Без формулы состояния web-цвет состояния не пересчитывается.
        const { web, ...own } = Object.fromEntries(
            Object.entries<unknown>({ web: paint.web, ...paint.own }).map(([platform, value]) => {
                const current = readPaint(value, platform as PaintPlatform);
                if (current?.kind !== 'color') return [platform, value];
                const values = getAdditionalColorValues(
                    current.color,
                    mode,
                    parsed.group,
                    parsed.subgroup,
                    token.getName(),
                );
                // Без формулы своё значение состояния остаётся своим, как и его web-цвет. Без правила для цвета
                // состояние сохраняет текущее значение и не получает белый.
                if (!values) return [platform, platform === 'web' ? undefined : target.getValue(platform as never)];
                return [platform, values[state] ?? target.getValue(platform as never)];
            }),
        );
        const stateWeb = webChanged ? web : target.getValue('web' as never);
        if (stateWeb === undefined) return;
        markEdited({ group: parsed.group, name: parsed.name }, target.getName());
        applyPaint(target, { web: stateWeb, own }, platforms);
    };

    /**
     * Значение определения и его состояний, которые считаются формулой. Состояния с ручным значением не меняются.
     */
    const writeField = (
        key: ColorTokenKey,
        mode: ColorMode,
        token: Token | undefined,
        paint: MemberPaint,
        platforms: readonly PaintPlatform[] = PLATFORMS,
    ) => {
        if (!token) return;
        markEdited(key, token.getName());
        const webChanged = JSON.stringify(token.getValue('web' as never)) !== JSON.stringify(paint.web);
        applyPaint(token, paint, platforms);
        const parsed = parseMemberName(token.getName());
        if (!parsed || parsed.state) return;
        COLOR_STATES.forEach((state) => {
            if (stateFormula(key, state))
                recomputeState(token, paint, mode, state, platforms.includes('web') && webChanged, platforms);
        });
    };

    return {
        /**
         * Хранимое значение выбранной платформы; scope=all перестраивает все платформы без сохранения своих значений.
         * iOS или Android — своё значение этой платформы, `undefined` — своё значение снова строится из web. Новое
         * значение определения переносится в связанные подтемы вместе со своими значениями платформ, правка подтемы
         * снимает её связь.
         */
        setValue(
            view: ColorTokenView,
            field: FieldId,
            platform: PaintPlatform,
            value: unknown,
            scope: PaintPlatform | 'all' = platform,
        ) {
            const { context, mode } = parseField(field);
            const state = view.state ?? null;
            // Состояние по формуле правится только через значение токена.
            if (state && stateFormula(view.key, state)) return;
            const token = memberToken(view.key, mode, context, state);
            if (!token) return;
            const platforms = scope === 'all' ? PLATFORMS : [platform];
            for (const originPlatform of platforms) markOrigin(view.key, token, originPlatform);
            // `undefined` у платформы — своего значения нет, оно строится из web.
            const { web, own } = paintOf(token);
            const next =
                platform === 'web'
                    ? { web: value, own: scope === 'all' ? {} : own }
                    : { web, own: { ...own, [platform]: value } };
            writeField(view.key, mode, token, next, platforms);
            // Ручная правка подтемы разрывает её связь с режимами явно, даже если значение совпало.
            if (context) for (const item of COLOR_MODES) detach(view.key, item, context, state);
            if (!context)
                for (const target of fieldsInheritingFrom(mode)) {
                    if (view.contexts[target.context].linked)
                        writeField(
                            view.key,
                            target.mode,
                            memberToken(view.key, target.mode, target.context, state),
                            next,
                            platforms,
                        );
                }
            schedule(view.key);
        },

        /** Правка значения поля строкой: HEX, ссылка или слои градиента. */
        setField(view: ColorTokenView, field: FieldId, value: string, scope: PaintPlatform | 'all' = 'web') {
            this.setValue(view, field, 'web', webValue(value), scope);
        },

        /** Значение выбора цвета для платформы. */
        setPaint(
            view: ColorTokenView,
            field: FieldId,
            platform: PaintPlatform,
            paint: Paint,
            scope: PaintPlatform | 'all' = platform,
        ) {
            const value = writePaint(paint, platform);
            this.setValue(view, field, platform, typeof value === 'string' ? webValue(value) : value, scope);
        },

        /**
         * «×» у строки платформы: значение снова строится из web. У связанной подтемы строка наследуется от режима и
         * убирается только у поля режима, поэтому вызов в обход интерфейса ничего не меняет.
         */
        removePlatform(view: ColorTokenView, field: FieldId, platform: NativePlatform) {
            const { context } = parseField(field);
            if (context && view.contexts[context].linked) return;
            this.setValue(view, field, platform, undefined);
        },

        /** Новая прозрачность значения: у ссылки — прозрачность ссылки, у HEX — альфа-канал. */
        setOpacity(
            view: ColorTokenView,
            field: FieldId,
            percent: number,
            platform: PaintPlatform = 'web',
            scope: PaintPlatform | 'all' = platform,
        ) {
            const { context, mode } = parseField(field);
            const base = context ? view.contexts[context].values[mode] : view.modes[mode];
            if (scope === 'all') {
                for (const target of PLATFORMS) this.setOpacity(view, field, percent, target, target);
                return;
            }
            // Без своего значения платформы прозрачность меняется у значения Web, из которого она строится.
            const current = platform === 'web' ? base : (base.native?.[platform] ?? base.platforms[platform] ?? base);
            if (!current) return;
            const opacity = Math.max(0, Math.min(100, Math.round(percent))) / 100;
            this.setValue(view, field, platform, webValue(withStopOpacity(current.value, opacity)), scope);
        },

        /** Восстанавливает наследование подтемы от значений режимов вместе со своими значениями платформ. */
        /** Разрывает связь подтемы: значения остаются прежними, но дальше не меняются вслед за режимами. */
        unlink(view: ColorTokenView, context: ColorContext) {
            for (const mode of COLOR_MODES) detach(view.key, mode, context, view.state ?? null);
            schedule(view.key);
        },

        relink(view: ColorTokenView, context: ColorContext) {
            const state = view.state ?? null;
            for (const mode of COLOR_MODES) {
                const member = memberToken(view.key, mode, context, state);
                if (member) {
                    session.detachments.set(member.getName(), false);
                    markOrigin(view.key, member, 'web');
                }
                const source = memberToken(view.key, inheritedMode(context, mode), null, state);
                if (source) writeField(view.key, mode, member, paintOf(source));
            }
            schedule(view.key);
        },

        /**
         * Переключатель «По формуле» состояния: выключение оставляет значения и отмечает значения подгруппы
         * `default` `detached`; включение пересчитывает все значения формулой от токена и снимает `detached` у
         * подгруппы `default` и подтем.
         */
        setStateFormula(view: ColorTokenView, formula: boolean) {
            const state = view.state;
            if (!state || !hasStateFormula(view.key.group)) return;
            for (const mode of COLOR_MODES) {
                const member = memberToken(view.key, mode, null, state);
                if (member) session.detachments.set(member.getName(), !formula);
            }
            if (formula)
                for (const context of [null, ...COLOR_CONTEXTS]) {
                    for (const mode of COLOR_MODES) {
                        const base = memberToken(view.key, mode, context);
                        if (!base) continue;
                        const member = memberToken(view.key, mode, context, state);
                        if (context && member) session.detachments.set(member.getName(), false);
                        recomputeState(base, paintOf(base), mode, state, true);
                    }
                }
            schedule(view.key);
        },

        /**
         * Добавляет состояние [state] токену: значения каждой темы дизайн-системы считаются от значений токена в этой
         * теме (формулой или копией), у текущей темы — от значений экрана. После `INVALID_TOKEN_FAMILY` из-за
         * изменившегося списка тем значения собираются заново и отправляются ещё раз.
         */
        async addState(view: ColorTokenView, state: ColorState): Promise<ColorTokenFamilyDto> {
            const key = view.key;
            const defaultId = session.definitions.get(`${key.group}.default.${key.name}`)?.id;
            if (!defaultId) throw new ColorTokenOperationError('not-found', 'Токен ещё не сохранён на сервере');
            const members = [...session.definitions].filter(([name]) => {
                const parsed = parseMemberName(name);
                return parsed?.group === key.group && parsed.name === key.name && !parsed.state;
            });
            const { theme: current } = theme();
            const fromTheme = (member: string) => (mode: ColorMode) => {
                const token = findColorToken(current, `${mode}.${member}`);
                const own = Object.fromEntries(
                    NATIVE_PLATFORMS.map((platform) => [
                        platform,
                        isOverridden(session, `${mode}.${member}`, platform),
                    ]),
                ) as Record<NativePlatform, boolean>;
                return {
                    web: token?.getValue('web' as never),
                    native: Object.fromEntries(
                        NATIVE_PLATFORMS.map((platform) => [platform, token?.getValue(platform as never)]),
                    ) as Record<NativePlatform, unknown>,
                    own,
                };
            };
            const fromValues =
                (values: TenantTokenValueDto[], member: string, id: string, type: string) => (mode: ColorMode) =>
                    // Тема без значений токена получает значения текущей темы.
                    stateBaseFromValues(values, id, type, mode) ?? fromTheme(member)(mode);
            const collect = async (): Promise<ColorTokenStateTenantValues[]> => {
                const { projectId, designSystemId, tenantId } = session.context;
                const [themes, values] = await Promise.all([
                    themesApi.list(projectId, designSystemId),
                    tokenRepository.loadValuesByTenant(
                        session.context,
                        members.map(([, definition]) => definition.id),
                    ),
                ]);
                return themes.map((item) => ({
                    tenantId: item.id,
                    members: members.map(([name, definition]) => ({
                        name: `${name}-${state}`,
                        values: stateItems(
                            name,
                            state,
                            item.id === tenantId
                                ? fromTheme(name)
                                : fromValues(values.get(item.id) ?? [], name, definition.id, definition.type),
                        ),
                    })),
                }));
            };
            let confirmation: ColorTokenStructure | undefined;
            let tenants = await collect();
            const send = () =>
                session.autosave.run((editRevision) =>
                    repository.addState(session.context, defaultId, state, tenants, editRevision).then((result) => {
                        confirmation = result.structure;
                        return result;
                    }),
                );
            let family: ColorTokenFamilyDto;
            try {
                family = await send();
            } catch (error) {
                if (!(error instanceof ColorTokenOperationError) || error.code !== 'INVALID_TOKEN_FAMILY') throw error;
                // Список тем кешируется: повтор читает его заново, иначе новая тема снова будет пропущена.
                const { projectId, designSystemId } = session.context;
                invalidateQueryCache(`themes:${projectId}:${designSystemId}`);
                tenants = await collect();
                family = await send();
            }
            const own = tenants.find((item) => item.tenantId === session.context.tenantId);
            const type: ColorTokenType = family.type ?? 'color';
            // Состояние наследует доступность токена: сервер создаёт его определения с тем же `enabled`.
            const enabled = findColorToken(current, `light.${key.group}.default.${key.name}`)?.getEnabled() ?? true;
            for (const member of own?.members ?? []) {
                const id = family.members.find((item) => item.name === member.name)?.tokenId;
                if (id) session.definitions.set(member.name, { id, type });
                for (const mode of COLOR_MODES) {
                    const name = `${mode}.${member.name}`;
                    const at = (platform: PaintPlatform) =>
                        member.values.find((value) => value.platform === platform && value.mode === mode)?.value;
                    // Обёртку снимает только цвет: градиент iOS и Android остаётся массивом слоёв, даже однослойный.
                    const unwrap = (value: unknown) =>
                        type === 'color' && Array.isArray(value) && value.length === 1 ? value[0] : value;
                    const token = new ColorToken(
                        { name, tags: name.split('.'), displayName: name, enabled },
                        {
                            web: new WebColor(unwrap(at('web')) as never),
                            ios: new IOSColor(unwrap(at('ios')) as never),
                            android: new AndroidColor(unwrap(at('android')) as never),
                        },
                    );
                    current.addToken(type, retyped(token, type) as never);
                    for (const platform of NATIVE_PLATFORMS) {
                        const overridden = member.values.find(
                            (value) => value.platform === platform && value.mode === mode,
                        )?.overridden;
                        if (overridden) session.overrides.set(`${name}:${platform}`, true);
                    }
                }
            }
            await refreshStructure(session, false, confirmation).catch(() => notify(session));
            return family;
        },

        /** Удаляет состояние токена во всех подгруппах и темах и убирает его определения из темы. */
        async removeState(view: ColorTokenView) {
            const state = view.state;
            const defaultId = session.definitions.get(`${view.key.group}.default.${view.key.name}`)?.id;
            if (!state || !defaultId)
                throw new ColorTokenOperationError('not-found', 'Токен ещё не сохранён на сервере');
            let confirmation: ColorTokenStructure | undefined;
            await session.autosave.run((editRevision) =>
                repository.deleteState(session.context, defaultId, state, editRevision).then((result) => {
                    confirmation = result.structure;
                    return { ...result, value: null };
                }),
            );
            const { theme: current } = theme();
            for (const token of familyTokens(current, view.key)) {
                const parsed = parseMemberName(token.getName());
                if (parsed?.state !== state) continue;
                current.removeToken(token.getName(), token.getType() as ColorTokenType);
                if (parsed.mode) session.definitions.delete(token.getName().slice(parsed.mode.length + 1));
            }
            // Удалённое состояние могло нести единственный градиент: сервер вернул члены с новым типом семейства.
            const retyped = confirmation?.definitions.find((definition) => {
                const parsed = parseMemberName(definition.name);
                return parsed?.group === view.key.group && parsed.name === view.key.name;
            });
            if (retyped) adoptFamilyType(session, view.key, retyped.type);
            await refreshStructure(session, false, confirmation).catch(() => notify(session));
        },

        resetContexts(view: ColorTokenView) {
            COLOR_CONTEXTS.forEach((context) => this.relink(view, context));
        },

        /**
         * Заполняет пустые значения неполного токена: уже заданные не меняются, основа — заданные Light и Dark,
         * а при их отсутствии — значения раздела. Пустые значения iOS и Android строятся из web.
         */
        fill(view: ColorTokenView, defaults: Record<ColorMode, string>) {
            const { theme: current } = theme();
            const base = {
                light: view.modes.light.value || defaults.light,
                dark: view.modes.dark.value || defaults.dark,
            };
            const isEmpty = (value: unknown) =>
                value === '' || value == null || (Array.isArray(value) && !value.length);
            // У состояния заполняются его определения: основа — его же Light и Dark, без формулы.
            const members = view.state
                ? newTokenMembers(view.key, base, (value) => value, view.state)
                : newTokenMembers(view.key, base, stateValue);
            for (const member of members) {
                for (const { mode, value } of member.values) {
                    const token = findColorToken(current, `${mode}.${member.name}`);
                    if (!token) continue;
                    const empty = PLATFORMS.filter((platform) => isEmpty(token.getValue(platform as never)));
                    if (!empty.length) continue;
                    markEdited(view.key, token.getName());
                    if (empty.includes('web')) token.setValue('web' as never, webValue(value) as never);
                    const web = token.getValue('web' as never);
                    for (const platform of NATIVE_PLATFORMS)
                        if (empty.includes(platform))
                            token.setValue(
                                platform as never,
                                deriveNative(web, platform, stopResolver(token.getName())) as never,
                            );
                }
            }
            schedule(view.key);
        },

        /** Создаёт токен в группе [groupId] на сервере и добавляет его определения в тему. */
        async create(
            key: ColorTokenKey,
            displayName: string,
            defaults: Record<ColorMode, string>,
            groupId: string | null,
        ): Promise<ColorTokenFamilyDto> {
            const members = newTokenMembers(key, defaults, stateValue);
            let confirmation: ColorTokenStructure | undefined;
            const family = await session.autosave.run((editRevision) =>
                repository
                    .create(
                        session.context,
                        {
                            type: 'color',
                            group: key.group,
                            name: key.name,
                            displayName,
                            groupId,
                            members: members.map((member) => ({
                                name: member.name,
                                values: member.values.flatMap(({ mode, value }) =>
                                    PLATFORMS.map((platform) => ({ platform, mode, paletteId: null, value: [value] })),
                                ),
                            })),
                        },
                        editRevision,
                    )
                    .then((result) => {
                        confirmation = result.structure;
                        return result;
                    }),
            );
            const { theme: current } = theme();
            const type: ColorTokenType = family.type ?? 'color';
            for (const member of members) {
                const id = family.members.find((item) => item.name === member.name)?.tokenId;
                if (id) session.definitions.set(member.name, { id, type });
                for (const { mode, value } of member.values) {
                    const name = `${mode}.${member.name}`;
                    const token = new ColorToken(
                        {
                            name,
                            tags: name.split('.'),
                            displayName: member.name === `${key.group}.default.${key.name}` ? displayName : name,
                            enabled: true,
                        },
                        { web: new WebColor(value), ios: new IOSColor(value), android: new AndroidColor(value) },
                    );
                    current.addToken(type, retyped(token, type) as never);
                }
            }
            await refreshStructure(session, false, confirmation).catch(() => notify(session));
            return family;
        },

        /** Создаёт группу (`parentId === null`) или подгруппу в конце соседей. */
        async createGroup(parentId: string | null, label: string): Promise<TokenGroupDto> {
            const group = await session.autosave.run((editRevision) =>
                groupRepository.create(session.context, { kind: 'color', parentId, label }, editRevision),
            );
            await refreshStructure(session);
            return group;
        },

        /** Переименование, перестановка или перенос подгруппы; токены перенесённой подгруппы переименовываются. */
        async updateGroup(groupId: string, input: UpdateTokenGroupInput): Promise<TokenGroupDto> {
            const group = await session.autosave.run((editRevision) =>
                groupRepository.update(session.context, groupId, input, editRevision),
            );
            await refreshStructure(session, input.parentId !== undefined);
            return group;
        },

        /** Удаляет группу с подгруппами и токенами во всех темах. */
        async removeGroup(groupId: string) {
            await session.autosave.run((editRevision) =>
                groupRepository
                    .remove(session.context, groupId, editRevision)
                    .then((result) => ({ ...result, value: null })),
            );
            await refreshStructure(session, true);
        },

        /**
         * Переносит токен в группу [groupId] на позицию [position] и при [name] переименовывает его. Возвращает
         * ключ строки токена после операции.
         */
        async move(view: ColorTokenView, groupId: string, position: number, name?: string): Promise<string> {
            const defaultId = session.definitions.get(`${view.key.group}.default.${view.key.name}`)?.id;
            if (!defaultId) throw new ColorTokenOperationError('not-found', 'Токен ещё не сохранён на сервере');
            let confirmation: ColorTokenStructure | undefined;
            const family = await session.autosave.run((editRevision) =>
                repository
                    .move(session.context, defaultId, { groupId, position, ...(name ? { name } : {}) }, editRevision)
                    .then((result) => {
                        confirmation = result.structure;
                        return result;
                    }),
            );
            session.autosave.forget(tokenId(view.key));
            await refreshStructure(session, true, confirmation);
            return tokenId({ group: family.group, name: family.name });
        },

        /** Определения семейства токена: режимы, подтемы и состояния с их именами. */
        family(view: ColorTokenView) {
            return [...session.definitions].filter(([name]) => {
                const parsed = parseMemberName(name);
                return parsed?.group === view.key.group && parsed.name === view.key.name;
            });
        },

        /**
         * Описание токена общее для семейства: сохраняется во всех определениях семейства (режимы, подтемы,
         * состояния) и сразу показывается в теме без перезагрузки.
         */
        async describe(view: ColorTokenView, description: string) {
            const ids = this.family(view).map(([, definition]) => definition.id);
            if (!ids.length) throw new ColorTokenOperationError('not-found', 'Токен ещё не сохранён на сервере');
            for (const id of ids) await repository.describe(session.context, id, description);
            familyTokens(theme().theme, view.key).forEach((token) => token.setDescription(description));
            notify(session);
        },

        /**
         * Включает или отключает токен: признак `enabled` меняется у всех определений семейства и сразу показывается в
         * теме. Признак принадлежит определению, поэтому действует во всех темах.
         */
        async setEnabled(view: ColorTokenView, enabled: boolean) {
            const ids = this.family(view).map(([, definition]) => definition.id);
            if (!ids.length) throw new ColorTokenOperationError('not-found', 'Токен ещё не сохранён на сервере');
            await saveTokenEnabled(session.context, ids, enabled, ['color', 'gradient']);
            familyTokens(theme().theme, view.key).forEach((token) => token.setEnabled(enabled));
            notify(session);
        },

        /** Удаляет токен на сервере и убирает его определения из темы. */
        async remove(view: ColorTokenView) {
            const defaultId = session.definitions.get(`${view.key.group}.default.${view.key.name}`)?.id;
            if (!defaultId) throw new ColorTokenOperationError('not-found', 'Токен ещё не сохранён на сервере');
            let confirmation: ColorTokenStructure | undefined;
            await session.autosave.run((editRevision) =>
                repository.delete(session.context, defaultId, editRevision).then((result) => {
                    confirmation = result.structure;
                    return { ...result, value: null };
                }),
            );
            session.autosave.forget(tokenId(view.key));
            const { theme: current } = theme();
            for (const token of familyTokens(current, view.key)) {
                current.removeToken(token.getName(), token.getType() as ColorTokenType);
                const parsed = parseMemberName(token.getName());
                if (parsed?.mode) session.definitions.delete(token.getName().slice(parsed.mode.length + 1));
            }
            // Позиции соседей пересчитаны сервером.
            await refreshStructure(session, false, confirmation).catch(() => notify(session));
        },

        /** Цветовые и градиентные записи прежнего черновика темы. */
        legacyDraft() {
            const name = session.designSystem?.getName() || '';
            return draftEntriesOfTypes(name, '0.1.0', ['color', 'gradient']);
        },

        /** Сохраняет записи прежнего черновика операциями над токенами и удаляет их из черновика. */
        async saveLegacyDraft() {
            const entries = this.legacyDraft();
            const { theme: current } = theme();
            for (const key of legacyDraftFamilies(entries)) {
                const defaultName = `${key.group}.default.${key.name}`;
                if (session.definitions.has(defaultName)) {
                    schedule(key, true);
                    continue;
                }
                // Токен из черновика уже есть в теме: создаётся с его значениями всех платформ, тема не меняется.
                const family = await session.autosave.run((editRevision) =>
                    repository.create(
                        session.context,
                        {
                            type: familyTokens(current, key).some((token) => token.getType() === 'gradient')
                                ? 'gradient'
                                : 'color',
                            group: key.group,
                            name: key.name,
                            displayName: draftDisplayName(current, key),
                            paletteGroupId: null,
                            members: familyCreateMembers(current, key),
                        },
                        editRevision,
                    ),
                );
                family.members.forEach((member) =>
                    session.definitions.set(member.name, { id: member.tokenId, type: family.type }),
                );
            }
            await session.autosave.flush();
            // Отправка очереди ошибок не бросает: о несохранённых правках говорит её состояние. Черновик
            // очищается только после успешной отправки, иначе его можно сохранить снова.
            const result = session.autosave.overall();
            if (result.state === 'error') throw result.error ?? new Error('Часть правок не сохранена');
            removeDraftEntries(
                session.designSystem?.getName() || '',
                '0.1.0',
                entries.map((entry) => entry.name),
            );
        },

        discardLegacyDraft() {
            const entries = this.legacyDraft();
            removeDraftEntries(
                session.designSystem?.getName() || '',
                '0.1.0',
                entries.map((entry) => entry.name),
            );
            session.reload();
        },

        /** «Повторить»: снимает отметку конфликта и отправляет несохранённые токены. */
        retry(id?: string) {
            session.conflict = null;
            session.autosave.retry(id);
            notify(session);
        },
    };
};

export type ColorTokenEditor = ReturnType<typeof createColorTokenEditor>;
