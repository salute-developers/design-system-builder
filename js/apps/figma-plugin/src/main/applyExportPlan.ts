import type {
    ExportCounts,
    ExportPlan,
    ExportReport,
    PlanCollection,
    PlanFontFile,
    PlanColor,
    PlanPaint,
    PlanSkip,
    PlanValue,
    PlanVariable,
    TextBinding,
} from '../shared/exportPlan';
import { FIGMA_EDITOR, type ExportEditor } from '../shared/editor';

/** Общие данные плагина: их читают и обновляют все инструменты DS Builder. */
const NAMESPACE = 'dsbuilder';
const KEY = 'key';
/** Дизайн-система переменной: ключ переходит только к переменной своей системы, а не чужой из того же файла. */
const DESIGN_SYSTEM = 'designSystem';
const MODES = 'modes';

/** Часть Plugin API, которая нужна записи; тесты подставляют поддельную реализацию. */
export type ExportFigmaApi = Pick<
    PluginAPI,
    | 'variables'
    | 'getLocalTextStylesAsync'
    | 'getLocalEffectStylesAsync'
    | 'getLocalPaintStylesAsync'
    | 'createTextStyle'
    | 'createEffectStyle'
    | 'createPaintStyle'
    | 'listAvailableFontsAsync'
    | 'loadFontAsync'
>;

type Keyed = { getSharedPluginData(namespace: string, key: string): string };

const keyOf = (item: Keyed) => item.getSharedPluginData(NAMESPACE, KEY);

const byKey = <T extends Keyed>(items: T[]) => {
    const map = new Map<string, T>();
    items.forEach((item) => {
        const key = keyOf(item);
        if (key) map.set(key, item);
    });
    return map;
};

const counts = (): ExportCounts => ({ collections: 0, variables: 0, textStyles: 0, effectStyles: 0, paintStyles: 0 });

/** Запись прекращается с причиной для отчёта. */
class ExportStopped extends Error {}

const rgb = ({ r, g, b }: PlanColor): RGB => ({ r, g, b });
const rgba = ({ r, g, b, a }: PlanColor): RGBA => ({ r, g, b, a });

/**
 * Матрица градиента Figma по углу CSS: ось градиента проходит через центр, а длина равна длине линии градиента CSS
 * в квадрате, поэтому крайние стопы ложатся в углы при 45°.
 */
export const gradientTransform = (angle: number): Transform => {
    const radians = (angle * Math.PI) / 180;
    const sin = Math.sin(radians);
    const cos = Math.cos(radians);
    const length = Math.abs(sin) + Math.abs(cos);
    return [
        [sin / length, -cos / length, 0.5 - (sin - cos) / (2 * length)],
        [cos, sin, 0.5 - (cos + sin) / 2],
    ];
};

type Lookup = (key: string) => Variable | undefined;

/**
 * Слой стиля; цвет сплошного слоя и стопов привязывается к переменной по ключу плана, поэтому один стиль меняется
 * вместе с режимом `01. Theme`. Ключ без переменной оставляет цвет из плана и попадает в [unbound].
 */
const figmaPaint = (
    paint: PlanPaint,
    lookup: Lookup,
    figma: ExportFigmaApi,
    unbound: Set<string>,
    editor: ExportEditor,
): Paint => {
    const variable = (key: string | undefined) => {
        const found = key ? lookup(key) : undefined;
        if (key && !found) unbound.add(key);
        return found;
    };
    if (paint.kind === 'solid') {
        const bound = variable(paint.key);
        // Альфа привязанного цвета живёт в переменной: прозрачность слоя умножилась бы на неё ещё раз.
        if (bound) {
            const solid: SolidPaint = { type: 'SOLID', color: rgb(paint.color), opacity: 1 };
            return figma.variables.setBoundVariableForPaint(solid, 'color', bound);
        }
        return { type: 'SOLID', color: rgb(paint.color), opacity: paint.color.a };
    }
    return {
        type: 'GRADIENT_LINEAR',
        gradientTransform: gradientTransform(paint.angle),
        gradientStops: paint.stops.map(({ position, color, key }) => {
            const bound = editor.gradientStopBindings ? variable(key) : undefined;
            const stop: ColorStop = { position, color: rgba(color) };
            return bound ? { ...stop, boundVariables: { color: figma.variables.createVariableAlias(bound) } } : stop;
        }),
    };
};

/** Начертания по насыщенности: имена стилей шрифтов в Figma не стандартизованы. */
const WEIGHT_STYLES: Record<number, string[]> = {
    100: ['Thin', 'Hairline'],
    200: ['ExtraLight', 'Extra Light', 'UltraLight', 'Ultra Light'],
    300: ['Light'],
    400: ['Regular', 'Normal', 'Book', 'Roman'],
    500: ['Medium'],
    600: ['SemiBold', 'Semi Bold', 'Semibold', 'DemiBold', 'Demi Bold'],
    700: ['Bold'],
    800: ['ExtraBold', 'Extra Bold', 'UltraBold', 'Heavy'],
    900: ['Black', 'Heavy'],
};

const normalizeName = (name: string) => name.toLowerCase().replace(/[\s_-]+/g, '');

const matchesWeight = (name: string, weight: number) =>
    name === String(weight) || WEIGHT_STYLES[weight]?.some((alias) => normalizeName(alias) === name);

const fontFor = (fonts: Font[], family: string, weight: number): FontName | null => {
    const prefix = normalizeName(family);
    const available = fonts.map((font) => font.fontName).filter((font) => font.family === family);
    const direct = available.find((font) => matchesWeight(normalizeName(font.style), weight));
    if (direct) return direct;
    return available.find((font) => {
        const name = normalizeName(font.style);
        return name.startsWith(prefix) && matchesWeight(name.slice(prefix.length), weight);
    }) ?? null;
};

const hasWeight = (file: PlanFontFile, weight: number) => {
    const basename = file.name.replace(/\.[^.]+$/, '');
    if (/italic|oblique/i.test(file.style ?? '') || /(?:italic|oblique)$/i.test(basename)) return false;
    const value = file.weight?.trim() || basename.split(/[-_]/).pop() || '';
    return matchesWeight(normalizeName(value), weight);
};

/** Применяет план к документу: находит объекты по общему ключу DS Builder и обновляет их, остальное создаёт. */
export const applyExportPlan = async (
    plan: ExportPlan,
    figma: ExportFigmaApi,
    editor: ExportEditor = FIGMA_EDITOR,
): Promise<ExportReport> => {
    const report: ExportReport = {
        source: plan.source,
        created: counts(),
        updated: counts(),
        stale: counts(),
        skipped: [...plan.skipped],
        notes: [...(plan.notes ?? [])],
        omitted: plan.omitted,
        missingFonts: [],
        fontFiles: [],
    };
    const touch = (created: boolean, kind: keyof ExportCounts) => {
        (created ? report.created : report.updated)[kind] += 1;
    };
    const skip = (entry: PlanSkip) => report.skipped.push(entry);

    if (!figma.variables) {
        report.failure = `Редактор не поддерживает переменные ${editor.name}.`;
        return report;
    }
    try {
        const variables = await writeVariables(plan, figma, touch, skip, report, editor);
        await writeEffectStyles(plan, variables, figma, touch, report);
        await writePaintStyles(plan, variables, figma, touch, report, editor);
        await writeTextStyles(plan, variables, figma, touch, skip, report, editor);
    } catch (error) {
        report.failure = error instanceof ExportStopped ? error.message : `${editor.name} отказала: ${String(error)}`;
    }
    report.fontFiles = (plan.fontFiles ?? []).filter((family) => report.missingFonts.includes(family.family));
    return report;
};

type Touch = (created: boolean, kind: keyof ExportCounts) => void;

/** Временное имя на время переименований: имена в коллекции уникальны, и обмен именами иначе невозможен. */
const temporaryName = (key: string) => `dsbuilder-tmp/${key}`;

/** Имя, которое устаревшая переменная DS Builder получает, когда её прежнее имя нужно плану. */
const staleName = (name: string, taken: Map<string, Variable>) => {
    let candidate = `${name} (устарело)`;
    for (let index = 2; taken.has(candidate); index += 1) candidate = `${name} (устарело ${index})`;
    return candidate;
};

const writeVariables = async (
    plan: ExportPlan,
    figma: ExportFigmaApi,
    touch: Touch,
    skip: (entry: PlanSkip) => void,
    report: ExportReport,
    editor: ExportEditor,
) => {
    const collections = plan.collections;
    const designSystem = plan.source.designSystemId ?? '';
    const all = await figma.variables.getLocalVariablesAsync();
    const existingCollections = byKey(await figma.variables.getLocalVariableCollectionsAsync());
    const existingVariables = byKey(all);
    const targets = new Map<string, VariableCollection>();
    const modeIds = new Map<string, Map<string, string>>();

    // Сначала коллекции и режимы: отказ тарифа не оставляет в файле переменных без значений.
    for (const planned of collections) {
        let collection = existingCollections.get(planned.key);
        const created = !collection;
        if (!collection) {
            collection = createCollection(figma, planned.name, editor);
            collection.setSharedPluginData(NAMESPACE, KEY, planned.key);
        }
        touch(created, 'collections');
        collection.name = planned.name;
        modeIds.set(planned.key, ensureModes(collection, planned, editor));
        targets.set(planned.key, collection);
    }

    const plannedKeys = new Set(collections.flatMap((item) => item.variables.map((variable) => variable.key)));
    const originalNames = new Map<Variable, string>();
    const written = new Map<string, Variable>();
    const blocked = new Map<Variable, string>();
    try {
        for (const planned of collections) {
            const collectionId = targets.get(planned.key)!.id;
            const renames = new Map<Variable, PlanVariable>();
            for (const variable of planned.variables) {
                const target = existingVariables.get(variable.key);
                if (target && target.variableCollectionId === collectionId && target.name !== variable.name) {
                    renames.set(target, variable);
                }
            }
            const byName = new Map(
                all
                    .filter((item) => item.variableCollectionId === collectionId)
                    .map((item) => [item.name, item] as const),
            );
            const claims = new Map<string, number>();
            planned.variables.forEach(({ name }) => claims.set(name, (claims.get(name) ?? 0) + 1));
            blockedRenames(renames, byName, claims, plannedKeys).forEach((reason, target) =>
                blocked.set(target, reason),
            );
            renames.forEach((variable, target) => {
                if (blocked.has(target)) return;
                originalNames.set(target, target.name);
                target.name = temporaryName(variable.key);
            });
        }
        for (const planned of collections) {
            const collection = targets.get(planned.key)!;
            const owners = new Map(
                all
                    .filter((item) => item.variableCollectionId === collection.id)
                    .map((item) => [item.name, item] as const),
            );
            for (const variable of planned.variables) {
                let target = existingVariables.get(variable.key);
                if (target && target.variableCollectionId !== collection.id) {
                    skip({ name: variable.name, reason: 'переменная с этим ключом лежит в другой коллекции' });
                    continue;
                }
                const blockedReason = target && blocked.get(target);
                if (blockedReason) {
                    skip({ name: variable.name, reason: blockedReason });
                    continue;
                }
                const owner = owners.get(variable.name);
                if (owner && owner !== target) {
                    const ownerKey = keyOf(owner);
                    if (!ownerKey || plannedKeys.has(ownerKey)) {
                        skip({
                            name: variable.name,
                            reason: !ownerKey
                                ? 'имя занято переменной, созданной не DS Builder'
                                : blocked.has(owner)
                                  ? 'имя занято переменной плана, которую нельзя переименовать'
                                  : 'в плане два объекта с этим именем',
                        });
                        continue;
                    }
                    const sameSystem =
                        designSystem !== '' && owner.getSharedPluginData(NAMESPACE, DESIGN_SYSTEM) === designSystem;
                    if (!target && sameSystem && owner.resolvedType === variable.type) {
                        // Ключ сменился, а имя то же (токен создан заново, у подтемы сменился запасной токен):
                        // переменная переходит к новому ключу, и привязанные слои продолжают обновляться.
                        existingVariables.delete(ownerKey);
                        owner.setSharedPluginData(NAMESPACE, KEY, variable.key);
                        target = owner;
                    } else {
                        // Устаревшая переменная DS Builder уступает имя и остаётся для привязанных слоёв.
                        owner.name = staleName(variable.name, owners);
                        owners.set(owner.name, owner);
                    }
                }
                touch(!target, 'variables');
                if (!target) {
                    target = figma.variables.createVariable(variable.name, collection, variable.type);
                    target.setSharedPluginData(NAMESPACE, KEY, variable.key);
                }
                // Повторный экспорт меняет только то, что отличается: каждая запись в документ стоит времени.
                if (designSystem && target.getSharedPluginData(NAMESPACE, DESIGN_SYSTEM) !== designSystem) {
                    target.setSharedPluginData(NAMESPACE, DESIGN_SYSTEM, designSystem);
                }
                if (target.name !== variable.name) target.name = variable.name;
                originalNames.delete(target);
                owners.set(variable.name, target);
                if (!same(target.scopes, variable.scopes)) target.scopes = variable.scopes as VariableScope[];
                written.set(variable.key, target);
            }
        }
    } finally {
        restoreNames(originalNames);
    }

    const lookup = (key: string) => written.get(key) ?? existingVariables.get(key);
    const colorOf = plannedColor(collections);
    let flattened = 0;
    for (const planned of collections) {
        const modes = modeIds.get(planned.key)!;
        for (const variable of planned.variables) {
            const target = written.get(variable.key);
            if (!target) continue;
            // `valuesByMode` в Figma собирается при каждом чтении: один раз на переменную.
            const current = target.valuesByMode;
            for (const [mode, value] of Object.entries(variable.values)) {
                const modeId = modes.get(mode);
                // Без ссылки с прозрачностью цвет записывается значением: вид тот же, связь с палитрой теряется.
                const flatten = !editor.composedColors && value.kind === 'alias' && value.opacity !== undefined;
                const flat = flatten ? colorOf(value, mode) : null;
                const resolved = !modeId ? null : flat ? rgba(flat) : flatten ? null : figmaValue(value, lookup, figma);
                if (modeId && resolved !== null) {
                    if (flat) flattened += 1;
                    if (!same(current[modeId], resolved)) target.setValueForMode(modeId, resolved);
                } else if (!modeId) skip({ name: variable.name, reason: `в коллекции нет режима ${mode}` });
                else if (flatten) skip({ name: variable.name, reason: unresolvedOpacity(mode, editor) });
                else skip({ name: variable.name, reason: `нет переменной для ссылки в режиме ${mode}` });
            }
        }
    }

    if (flattened) {
        report.notes.push({
            name: 'Цвета с прозрачностью',
            reason: `записаны цветом без ссылки на палитру: ${flattened}. ${editor.name} не поддерживает ссылку с прозрачностью`,
        });
    }

    existingVariables.forEach((_, key) => {
        if (!plannedKeys.has(key)) report.stale.variables += 1;
    });
    const plannedCollections = new Set(collections.map((collection) => collection.key));
    existingCollections.forEach((_, key) => {
        if (!plannedCollections.has(key)) report.stale.collections += 1;
    });
    return lookup;
};

/**
 * Переименования, которые нельзя выполнить, с причиной. Имя освобождает только устаревшая переменная DS Builder или
 * переменная плана, которая сама переименовывается; иначе пропуск тянет за собой всю цепочку `A → B → C`. Имя, которое
 * в плане носят два объекта, не достаётся переименованию: первым его может занять другой объект. Проверка идёт до
 * временных имён: пропущенное посреди цепочки переименование оставило бы переменную без прежнего имени.
 */
const blockedRenames = (
    renames: Map<Variable, PlanVariable>,
    byName: Map<string, Variable>,
    claims: Map<string, number>,
    plannedKeys: Set<string>,
) => {
    const blocked = new Map<Variable, string>();
    for (let changed = true; changed; ) {
        changed = false;
        renames.forEach((variable, target) => {
            if (blocked.has(target)) return;
            if ((claims.get(variable.name) ?? 0) > 1) {
                blocked.set(target, 'в плане два объекта с этим именем');
                changed = true;
                return;
            }
            const owner = byName.get(variable.name);
            if (!owner || owner === target) return;
            const key = keyOf(owner);
            if (key && (!plannedKeys.has(key) || (renames.has(owner) && !blocked.has(owner)))) return;
            blocked.set(
                target,
                key
                    ? 'имя занято переменной плана, которую нельзя переименовать'
                    : 'имя занято переменной, созданной не DS Builder',
            );
            changed = true;
        });
    }
    return blocked;
};

/** Переменные, оставшиеся на временном имени после пропуска или отказа Figma, получают прежнее имя, если оно свободно. */
const restoreNames = (originalNames: Map<Variable, string>) => {
    originalNames.forEach((name, variable) => {
        for (const candidate of [name, `${name} (устарело)`, `${name} (устарело ${variable.id})`]) {
            try {
                variable.name = candidate;
                return;
            } catch {
                // Прежнее имя уже заняла другая переменная плана: пробуем имя с пометкой.
            }
        }
    });
};

/** Режимы коллекции по ключам плана; соответствие ключей и `modeId` хранится в общих данных коллекции. */
const ensureModes = (collection: VariableCollection, planned: PlanCollection, editor: ExportEditor) => {
    const saved = parseModes(collection.getSharedPluginData(NAMESPACE, MODES));
    const ids = new Map<string, string>();
    const alive = new Set(collection.modes.map((mode) => mode.modeId));
    // Свободный режим занимается, только пока соответствие не сохранено: режимы дизайнера не переименовываются.
    const free = Object.keys(saved).length ? [] : collection.modes.map((mode) => mode.modeId);
    let complete = false;
    try {
        for (const mode of planned.modes) {
            let id = saved[mode.key];
            if (!id || !alive.has(id)) id = free.shift() ?? addMode(collection, mode.name, editor);
            // Соответствие раньше переименования: отказ `renameMode` не теряет только что добавленный режим.
            ids.set(mode.key, id);
            collection.renameMode(id, mode.name);
        }
        complete = true;
    } finally {
        // Отказ тарифа посреди списка: добавленные режимы и ещё не пройденные сохранённые остаются в соответствии,
        // иначе повторный экспорт создал бы их заново и снова упёрся в лимит.
        const next = complete ? Object.fromEntries(ids) : { ...saved, ...Object.fromEntries(ids) };
        collection.setSharedPluginData(NAMESPACE, MODES, JSON.stringify(next));
    }
    return ids;
};

/** Отказ создать коллекцию — чаще всего лимит тарифа: созданное до него остаётся, переменных без значений нет. */
const createCollection = (figma: ExportFigmaApi, name: string, editor: ExportEditor) => {
    try {
        return figma.variables.createVariableCollection(name);
    } catch (error) {
        throw new ExportStopped(
            `${editor.name} не разрешила создать коллекцию «${name}»: ${String(error)}. ` +
                'Число коллекций может быть ограничено тарифом.',
        );
    }
};

const addMode = (collection: VariableCollection, name: string, editor: ExportEditor) => {
    try {
        return collection.addMode(name);
    } catch (error) {
        throw new ExportStopped(
            `${editor.name} не разрешила добавить режим «${name}» в коллекцию «${collection.name}»: ${String(error)}. ` +
                'Число режимов ограничено тарифом файла.',
        );
    }
};

const parseModes = (raw: string): Record<string, string> => {
    try {
        const parsed: unknown = raw ? JSON.parse(raw) : {};
        return parsed && typeof parsed === 'object' ? (parsed as Record<string, string>) : {};
    } catch {
        return {};
    }
};

/**
 * Цвет ссылки по значениям плана: режим берётся тот же, а у коллекции с одним режимом — единственный. Прозрачность
 * ссылки в процентах умножается на альфу цвета.
 */
/** Ссылку с прозрачностью редактор не принимает, а готовый цвет по плану не вычислился: цель ссылки не цвет или её нет. */
const unresolvedOpacity = (mode: string, editor: ExportEditor) =>
    `ссылка с прозрачностью в режиме ${mode} не записана: ${editor.name} не принимает её, ` +
    'а в плане нет цвета, на который она ведёт';

const plannedColor = (collections: PlanCollection[]) => {
    const entries = new Map(
        collections.flatMap((collection) =>
            collection.variables.map((variable) => [variable.key, { variable, collection }] as const),
        ),
    );
    const resolve = (value: PlanValue, mode: string, depth: number): PlanColor | null => {
        if (value.kind === 'color') return value;
        if (value.kind !== 'alias' || depth > entries.size) return null;
        const entry = entries.get(value.key);
        if (!entry) return null;
        const { variable, collection } = entry;
        const own =
            variable.values[mode] ??
            (collection.modes.length === 1 ? variable.values[collection.modes[0].key] : undefined);
        const color = own ? resolve(own, mode, depth + 1) : null;
        return color && value.opacity !== undefined ? { ...color, a: (color.a * value.opacity) / 100 } : color;
    };
    return (value: PlanValue, mode: string) => resolve(value, mode, 0);
};

/** Допуск сравнения чисел: Figma хранит каналы цвета во float32, и прочитанное значение чуть отличается. */
const EPSILON = 1e-4;

/** Равенство значений Figma: структурное, числа — с допуском [EPSILON]. */
export const same = (current: unknown, next: unknown): boolean => {
    if (typeof current === 'number' && typeof next === 'number') return Math.abs(current - next) <= EPSILON;
    if (Array.isArray(current) && Array.isArray(next)) {
        return current.length === next.length && current.every((item, index) => same(item, next[index]));
    }
    if (current && next && typeof current === 'object' && typeof next === 'object') {
        const keys = Object.keys(next);
        return (
            keys.length === Object.keys(current).length &&
            keys.every((key) => same((current as Record<string, unknown>)[key], (next as Record<string, unknown>)[key]))
        );
    }
    return current === next;
};

const figmaValue = (
    value: PlanValue,
    lookup: (key: string) => Variable | undefined,
    figma: ExportFigmaApi,
): VariableValue | null => {
    if (value.kind === 'color') return rgba(value);
    if (value.kind === 'number' || value.kind === 'string') return value.value;
    const target = lookup(value.key);
    if (!target) return null;
    const alias = figma.variables.createVariableAlias(target);
    return value.opacity === undefined ? alias : { color: alias, opacity: value.opacity };
};

const writeEffectStyles = async (
    plan: ExportPlan,
    lookup: Lookup,
    figma: ExportFigmaApi,
    touch: Touch,
    report: ExportReport,
) => {
    const existing = byKey(await figma.getLocalEffectStylesAsync());
    for (const planned of plan.effectStyles) {
        let style = existing.get(planned.key);
        touch(!style, 'effectStyles');
        if (!style) {
            style = figma.createEffectStyle();
            style.setSharedPluginData(NAMESPACE, KEY, planned.key);
        }
        style.name = planned.name;
        let unbound = false;
        style.effects = planned.shadows.map((shadow): Effect => {
            const effect: DropShadowEffect = {
                type: 'DROP_SHADOW',
                color: rgba(shadow.color),
                offset: { x: shadow.x, y: shadow.y },
                radius: shadow.blur,
                spread: shadow.spread,
                visible: true,
                blendMode: 'NORMAL',
            };
            if (!shadow.colorKey) return effect;
            // Цвет слоя со ссылкой на палитру берётся из переменной `ShadowColors/…` вместе с прозрачностью.
            const variable = lookup(shadow.colorKey);
            if (!variable) unbound = true;
            return variable ? figma.variables.setBoundVariableForEffect(effect, 'color', variable) : effect;
        });
        if (unbound) {
            report.notes.push({
                name: planned.name,
                reason: 'цвет слоя тени не привязан к переменной: переменной нет',
            });
        }
    }
    report.stale.effectStyles = staleCount(existing, plan.effectStyles);
};

const writePaintStyles = async (
    plan: ExportPlan,
    lookup: Lookup,
    figma: ExportFigmaApi,
    touch: Touch,
    report: ExportReport,
    editor: ExportEditor,
) => {
    const existing = byKey(await figma.getLocalPaintStylesAsync());
    for (const planned of plan.paintStyles) {
        let style = existing.get(planned.key);
        touch(!style, 'paintStyles');
        if (!style) {
            style = figma.createPaintStyle();
            style.setSharedPluginData(NAMESPACE, KEY, planned.key);
        }
        style.name = planned.name;
        // В Figma верхний слой — последний, в CSS — первый.
        const unbound = new Set<string>();
        style.paints = [...planned.paints].reverse().map((paint) => figmaPaint(paint, lookup, figma, unbound, editor));
        if (unbound.size) {
            report.notes.push({
                name: planned.name,
                reason: 'цвет слоя не привязан к переменной: переменной стопа нет',
            });
        }
    }
    const withStops = plan.paintStyles.filter((style) =>
        style.paints.some((paint) => paint.kind === 'linear' && paint.stops.some((stop) => stop.key)),
    ).length;
    // Защита на случай плана с переменными стопов: для такого редактора план строится парами стилей.
    if (!editor.gradientStopBindings && withStops) {
        report.notes.push({
            name: 'Стопы градиентов',
            reason: `цвета стопов записаны значениями в стилях: ${withStops}. ${editor.name} не привязывает стопы к переменным`,
        });
    }
    report.stale.paintStyles = staleCount(existing, plan.paintStyles);
};

const BINDINGS: TextBinding[] = ['fontFamily', 'fontSize', 'lineHeight', 'letterSpacing', 'fontWeight'];

const writeTextStyles = async (
    plan: ExportPlan,
    lookup: (key: string) => Variable | undefined,
    figma: ExportFigmaApi,
    touch: Touch,
    skip: (entry: PlanSkip) => void,
    report: ExportReport,
    editor: ExportEditor,
) => {
    const styles = plan.textStyles;
    const existing = byKey(await figma.getLocalTextStylesAsync());
    report.stale.textStyles = staleCount(existing, styles);
    if (!styles.length) return;
    const fonts = await figma.listAvailableFontsAsync();
    let unboundStyles = 0;
    // Начертание загружается один раз на экспорт, а не на каждый стиль: у темы десятки стилей одного шрифта.
    const loading = new Map<string, Promise<void>>();
    const load = (font: FontName) => {
        const id = `${font.family}\u0000${font.style}`;
        if (!loading.has(id)) loading.set(id, figma.loadFontAsync(font));
        return loading.get(id)!;
    };
    for (const planned of styles) {
        const font = fontFor(fonts, planned.fontFamily, planned.fontWeight);
        if (!font) {
            const family = plan.fontFiles?.find((item) => item.family === planned.fontFamily);
            if (family && !family.files.some((file) => hasWeight(file, planned.fontWeight))) {
                skip({
                    name: planned.name,
                    reason: `в файлах темы у семейства ${planned.fontFamily} нет начертания ${planned.fontWeight}`,
                });
                continue;
            }
            if (!report.missingFonts.includes(planned.fontFamily)) report.missingFonts.push(planned.fontFamily);
            skip({
                name: planned.name,
                reason: `шрифт ${planned.fontFamily} с насыщенностью ${planned.fontWeight} не найден в ${editor.name}`,
            });
            continue;
        }
        try {
            await load(font);
        } catch (error) {
            skip({ name: planned.name, reason: `шрифт ${font.family} ${font.style} не загрузился: ${String(error)}` });
            continue;
        }
        let style = existing.get(planned.key);
        touch(!style, 'textStyles');
        if (!style) {
            style = figma.createTextStyle();
            style.setSharedPluginData(NAMESPACE, KEY, planned.key);
        }
        style.name = planned.name;
        style.fontName = font;
        style.fontSize = planned.fontSize;
        style.lineHeight = { unit: 'PIXELS', value: planned.lineHeight };
        style.letterSpacing = { unit: 'PIXELS', value: planned.letterSpacing };
        // У текстового стиля Pixso нет привязки к переменным: значения из плана уже записаны выше.
        if (typeof style.setBoundVariable !== 'function') {
            unboundStyles += 1;
            continue;
        }
        for (const field of BINDINGS) {
            const key = planned.bindings[field];
            const variable = key ? lookup(key) : undefined;
            style.setBoundVariable(field, variable ?? null);
        }
    }
    if (unboundStyles) {
        report.notes.push({
            name: 'Текстовые стили',
            reason: `записаны без привязки к 03. Typography: ${unboundStyles}. ${editor.name} не привязывает текстовый стиль к переменным`,
        });
    }
};

const staleCount = (existing: Map<string, unknown>, planned: Array<{ key: string }>) => {
    const keys = new Set(planned.map((item) => item.key));
    return [...existing.keys()].filter((key) => !keys.has(key)).length;
};
