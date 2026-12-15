import {
    TYPOGRAPHY_SCREENS,
    TYPOGRAPHY_VARIANTS,
    type TypographyOverride,
    type TypographyPlatform,
    type TypographyOverridePlatform,
    type TypographyScreen,
    type TypographyStyle,
    type TypographyStyleChange,
    type TypographyStyles,
    type TypographyValueAddress,
    type TypographyVariant,
} from './types';

/** Пары ключа и значения частичной записи; отсутствующие ключи пропускаются. */
export const definedEntries = <K extends string, V>(record: Partial<Record<K, V>> | undefined): Array<[K, V]> =>
    (Object.keys(record ?? {}) as K[])
        .map((key) => [key, record?.[key]] as [K, V | undefined])
        .filter((entry): entry is [K, V] => entry[1] !== undefined);

/** Системные группы в порядке дерева и борда: не переименовываются и не удаляются; свои группы идут после них. */
export const TYPOGRAPHY_GROUPS: ReadonlyArray<{ id: string; label: string }> = [
    { id: 'display', label: 'Display' },
    { id: 'header', label: 'Header' },
    { id: 'body', label: 'Body' },
    { id: 'text', label: 'Text' },
];

/** Образцы текста прототипа (`typographySampleText`). */
const SAMPLES: Record<string, string> = {
    display: 'Aa',
    header: 'Заголовок интерфейса',
    body: 'Съешь ещё этих мягких французских булок',
    text: 'Текстовый стиль интерфейса',
};

/** Начертание стиля для показа: выбранное, а если его у стиля нет — первое из имеющихся. */
export const styleVariant = (style: TypographyStyle, wanted: TypographyVariant): TypographyVariant =>
    style.variants[wanted] ? wanted : (TYPOGRAPHY_VARIANTS.find(({ id }) => style.variants[id])?.id ?? 'normal');

export const variantSize = (style: TypographyStyle, variant: TypographyVariant) =>
    style.variants[variant]?.sizePx ?? style.sizePx;

/** Старый формат хранит один размер для всех начертаний платформы. */
const platformSizes = (style: TypographyStyle, own?: TypographyOverride): NonNullable<TypographyOverride['sizes']> =>
    own?.sizes ?? Object.fromEntries(definedEntries(style.variants).map(([id]) => [id, own?.sizePx]));

/** Веса в списке начертаний прототипа. */
export const TYPOGRAPHY_WEIGHTS: ReadonlyArray<{ value: number; label: string }> = [
    { value: 300, label: '300 / Light' },
    { value: 400, label: '400 / Regular' },
    { value: 500, label: '500 / Medium' },
    { value: 600, label: '600 / SemiBold' },
    { value: 700, label: '700 / Bold' },
    { value: 800, label: '800 / ExtraBold' },
];

/** Стиль по умолчанию при открытии раздела и при переключении на экран без выбранного стиля. */
export const DEFAULT_STYLE_KEY = 'body.m';

export const styleKey = (style: Pick<TypographyStyle, 'group' | 'size'>) => `${style.group}.${style.size}`;

export const groupLabel = (group: string) =>
    TYPOGRAPHY_GROUPS.find((item) => item.id === group)?.label ?? group.charAt(0).toUpperCase() + group.slice(1);

/** Системная ли группа: Display, Header, Body и Text. */
export const isSystemGroup = (group: string) => TYPOGRAPHY_GROUPS.some((item) => item.id === group);

/**
 * Название стиля — его имя в группе, без группы, как у радиуса: шкала размеров и заголовки — заглавными (`M`, `XL`,
 * `H1`), остальное как есть (`promo-title`).
 */
export const styleLabel = (style: Pick<TypographyStyle, 'size'>) =>
    /^(x*[sml]|h\d+)$/.test(style.size) ? style.size.toUpperCase() : style.size;

/** Полное название стиля для сообщений и поиска: `Body M`, `Caption promo-title`. */
export const styleTitle = (style: Pick<TypographyStyle, 'group' | 'size'>) =>
    `${groupLabel(style.group)} ${styleLabel(style)}`;

/**
 * Имя нового или переименованного стиля из ввода: латиница в нижнем регистре, цифры и дефис между ними; пробелы
 * становятся дефисами, остальное отбрасывается.
 */
export const normalizeStyleSize = (input: string) =>
    input
        .trim()
        .toLowerCase()
        .replace(/\s+/g, '-')
        .replace(/[^a-z0-9-]/g, '')
        .replace(/-+/g, '-')
        .replace(/^-|-$/g, '');

/** Имя группы из ввода: латиница в нижнем регистре, остальное отбрасывается. */
export const normalizeGroupName = (input: string) =>
    input
        .trim()
        .toLowerCase()
        .replace(/[^a-z]/g, '');

/**
 * Имя новой или переименованной группы из ввода или текст ошибки: пустое, длиннее 32 знаков, `dspl` (так генератор
 * называет Display) или группа, которая уже есть; группа [except] (переименовываемая) не мешает.
 */
export const groupNameRequest = (
    input: string,
    groups: ReadonlyArray<string>,
    except?: string,
): { name: string } | { error: string } => {
    const name = normalizeGroupName(input);
    if (!/^[a-z]{1,32}$/.test(name)) return { error: 'Имя группы — латиница до 32 букв, например caption.' };
    if (name === 'dspl') return { error: 'Имя dspl занято: так пакет называет группу Display.' };
    if (name !== except && (isSystemGroup(name) || groups.includes(name)))
        return { error: `Группа ${groupLabel(name)} уже есть в теме.` };
    return { name };
};

/**
 * Размер стиля группы [group] из ввода или текст ошибки: пустой размер или стиль, который уже есть на одном из
 * экранов; стиль [except] (переименовываемый) не мешает.
 */
export const styleSizeRequest = (
    group: string,
    input: string,
    styles: ReadonlyArray<Pick<TypographyStyle, 'group' | 'size'>>,
    except?: string,
): { size: string } | { error: string } => {
    const size = normalizeStyleSize(input);
    if (!size) return { error: 'Имя стиля — латиница, цифры и дефис, например xl или promo-title.' };
    // Каждый стиль создаёт три начертания: «m normal» дал бы токены m-normal.normal, m-normal.medium и m-normal.bold.
    if (/(^|-)(normal|regular|medium|bold)$/.test(size))
        return { error: 'Начертание указывать не нужно: у стиля всегда есть Regular, Medium и Bold.' };
    const key = styleKey({ group, size });
    if (key !== except && styles.some((style) => styleKey(style) === key))
        return { error: `Стиль ${styleTitle({ group, size })} уже есть в теме.` };
    return { size };
};

export const sampleText = (group: string) => SAMPLES[group] ?? 'Системный текстовый стиль';

export const screenLabel = (screen: TypographyScreen) =>
    TYPOGRAPHY_SCREENS.find((item) => item.id === screen)?.label ?? screen;

/** Стили экрана из ответа чтения. */
export const screenStyles = (styles: TypographyStyles | null, screen: TypographyScreen) =>
    styles?.screens.find((item) => item.screen === screen)?.styles ?? [];

/** Стили экрана по группам: системные, затем свои в порядке появления. */
export const groupStyles = (styles: TypographyStyle[], query = '') => {
    const search = query.trim().toLowerCase();
    const known = TYPOGRAPHY_GROUPS.map((group) => group.id);
    const groups = [...known, ...new Set(styles.map((style) => style.group).filter((group) => !known.includes(group)))];
    return groups
        .map((group) => ({
            id: group,
            label: groupLabel(group),
            styles: styles.filter(
                (style) =>
                    style.group === group &&
                    (!search || `${styleTitle(style)} ${style.size}`.toLowerCase().includes(search)),
            ),
        }))
        .filter((group) => group.styles.length > 0);
};

/**
 * Группы экрана для дерева и борда: группы прототипа показываются всегда, у группы без стилей — пустой список
 * («Не настроено в текущей теме»). Если на экране нет ни одного стиля, групп нет: раздел пуст.
 */
export const screenGroups = (styles: TypographyStyle[]) => {
    if (!styles.length) return [];
    const configured = groupStyles(styles);
    const known = TYPOGRAPHY_GROUPS.map(({ id, label }) => ({
        id,
        label,
        styles: configured.find((group) => group.id === id)?.styles ?? [],
    }));
    return [...known, ...configured.filter((group) => !known.some((item) => item.id === group.id))];
};

/** Объединяет правки одного стиля: поздние значения заменяют ранние, веса объединяются. */
export const mergeChanges = (first: TypographyStyleChange, next: TypographyStyleChange): TypographyStyleChange => ({
    ...first,
    ...next,
    ...(first.weights || next.weights ? { weights: { ...first.weights, ...next.weights } } : {}),
});

/** Соответствие полей команды полям значения стиля. */
const STYLE_FIELDS = {
    fontFamily: 'fontFamily',
    lineHeight: 'lineHeightPx',
    letterSpacing: 'letterSpacingEm',
} as const;
const styleFields = Object.entries(STYLE_FIELDS) as Array<
    [keyof typeof STYLE_FIELDS, (typeof STYLE_FIELDS)[keyof typeof STYLE_FIELDS]]
>;

/** Изменённые значения: семейство — на всех экранах, размеры — только на выбранном. */
const changedValues = (style: TypographyStyle, change: TypographyStyleChange, screen: TypographyScreen) =>
    Object.fromEntries(
        styleFields
            .filter(([field]) => change[field] !== undefined && (field === 'fontFamily' || style.screen === screen))
            .map(([field, property]) => [property, change[field]]),
    ) as Omit<TypographyOverride, 'weights'>;

/** Свои значения без полей, которые совпадают с вебом: такое поле снова строится из веба. */
const normalizeOverrides = (style: TypographyStyle): TypographyStyle => {
    const overrides: NonNullable<TypographyStyle['overrides']> = {};
    definedEntries(style.overrides).forEach(([platform, override]) => {
        const weights = Object.fromEntries(
            definedEntries(override.weights).filter(([variant, weight]) => weight !== style.variants[variant]?.weight),
        ) as Partial<Record<TypographyVariant, number>>;
        const next: TypographyOverride = Object.fromEntries(
            styleFields
                .map(([, property]) => [property, override[property]] as const)
                .filter(([property, value]) => value !== undefined && value !== style[property]),
        );
        const sizes = Object.fromEntries(
            definedEntries(override.sizes).filter(([id, size]) => size !== variantSize(style, id)),
        );
        if (Object.keys(sizes).length) next.sizes = sizes;
        if (override.sizePx !== undefined && override.sizePx !== style.sizePx) next.sizePx = override.sizePx;
        if (Object.keys(weights).length) next.weights = weights;
        if (Object.keys(next).length) overrides[platform] = next;
    });
    return { ...style, overrides };
};

/** Стиль после правки своего значения платформы: размеры — на экране правки, веса — на всех экранах. */
const applyPlatformChange = (
    style: TypographyStyle,
    change: TypographyStyleChange & { platform: TypographyOverridePlatform },
    screen: TypographyScreen,
): TypographyStyle => {
    const current = style.overrides?.[change.platform] ?? {};
    const next: TypographyOverride = {
        ...current,
        ...changedValues(style, change, screen),
        ...(change.weights ? { weights: { ...current.weights, ...change.weights } } : {}),
    };
    return normalizeOverrides({ ...style, overrides: { ...style.overrides, [change.platform]: next } });
};

/** Фактические значения выбранной платформы, включая унаследованные поля Web. */
export const styleForPlatform = (style: TypographyStyle, platform: TypographyPlatform | 'all'): TypographyStyle => {
    const overrides: Partial<Record<TypographyPlatform | 'all', TypographyOverride>> = style.overrides ?? {};
    const own = overrides[platform];
    if (!own) return style;

    const sizes = platformSizes(style, own);
    const variants = Object.fromEntries(
        definedEntries(style.variants).map(([id, view]) => [
            id,
            {
                ...view,
                weight: own.weights?.[id] ?? view.weight,
                sizePx: sizes[id] ?? variantSize(style, id),
            },
        ]),
    );
    return {
        ...style,
        fontFamily: own.fontFamily ?? style.fontFamily,
        sizePx: variants[styleVariant(style, 'normal')]?.sizePx ?? style.sizePx,
        lineHeightPx: own.lineHeightPx ?? style.lineHeightPx,
        letterSpacingEm: own.letterSpacingEm ?? style.letterSpacingEm,
        variants,
    };
};

/** Сохранение прежних значений платформы при явной правке только Web. */
const retainedPlatformChange = (
    style: TypographyStyle,
    change: TypographyStyleChange,
    platform: TypographyOverridePlatform,
): TypographyStyleChange => {
    const previous = styleForPlatform(style, platform);
    return {
        ...change,
        ...Object.fromEntries(
            styleFields
                .filter(([field]) => change[field] !== undefined)
                .map(([field, property]) => [field, previous[property] ?? style[property]]),
        ),
        weights:
            change.weights &&
            Object.fromEntries(
                definedEntries(change.weights).map(([variant, value]) => [
                    variant,
                    previous.variants[variant]?.weight ?? value,
                ]),
            ),
    };
};

/** Меняет размер адресованного токена и сохраняет свои значения остальных начертаний и платформ. */
const applyVariantSize = (
    style: TypographyStyle,
    variant: TypographyVariant,
    size: number,
    change: TypographyStyleChange,
): TypographyStyle => {
    const updates: Partial<Record<TypographyPlatform, number>> = change.allPlatforms
        ? { web: size, ios: size, android: size }
        : { [change.platform ?? 'web']: size };
    const first = styleVariant(style, 'normal');

    // Фиксируем унаследованные размеры до смены общего sizePx в старом формате.
    const variants = Object.fromEntries(
        definedEntries(style.variants).map(([id, view]) => [id, { ...view, sizePx: variantSize(style, id) }]),
    );
    const selected = variants[variant];
    if (selected) selected.sizePx = updates.web ?? selected.sizePx;

    const overrides = { ...style.overrides };
    for (const target of ['ios', 'android'] as const) {
        const sizes = { ...platformSizes(style, overrides[target]) };
        if (change.platform === 'web') sizes[variant] ??= variantSize(style, variant);
        sizes[variant] = updates[target] ?? sizes[variant];
        overrides[target] = { ...overrides[target], sizes, sizePx: sizes[first] };
    }
    return { ...style, sizePx: variants[first]?.sizePx ?? style.sizePx, variants, overrides };
};

/** Стиль после правки [change] на экране [screen]: размеры меняются только на нём, веса и семейство — везде. */
export const applyChange = (
    style: TypographyStyle,
    change: TypographyStyleChange,
    screen: TypographyScreen,
    variant: TypographyVariant = 'normal',
): TypographyStyle => {
    if (style.screen === screen && change.size !== undefined) {
        style = applyVariantSize(style, variant, change.size, change);
    }
    if (change.platform && change.platform !== 'web')
        return applyPlatformChange(style, { ...change, platform: change.platform }, screen);
    const variants = { ...style.variants };
    definedEntries(change.weights).forEach(([variant, weight]) => {
        const current = variants[variant];
        if (current) variants[variant] = { ...current, weight };
    });
    let next = normalizeOverrides({ ...style, ...changedValues(style, change, screen), variants });
    if (change.allPlatforms || change.platform === 'web') {
        for (const platform of ['ios', 'android'] as const) {
            const platformChange = change.platform === 'web' ? retainedPlatformChange(style, change, platform) : change;
            next = applyPlatformChange(next, { ...platformChange, platform }, screen);
        }
    }
    return next;
};

/** Стили темы после правки стиля [key] на экране [screen]. */
export const applyStyleChange = (
    styles: TypographyStyles,
    key: string,
    screen: TypographyScreen,
    change: TypographyStyleChange,
    variant: TypographyVariant = 'normal',
): TypographyStyles => ({
    ...styles,
    screens: styles.screens.map((item) => ({
        ...item,
        styles: item.styles.map((style) =>
            styleKey(style) === key ? applyChange(style, change, screen, variant) : style,
        ),
    })),
});

/**
 * Стили темы после ответа изменения [change]: стиль на экране ответа заменяется, изменённые веса и семейство
 * переносятся на стиль других экранов — сервер записал их на всех экранах.
 */
export const applyUpdatedStyle = (
    styles: TypographyStyles,
    updated: TypographyStyle,
    change: TypographyStyleChange,
): TypographyStyles => {
    const key = styleKey(updated);
    const weights = change.platform
        ? change.weights
        : (Object.fromEntries(
              definedEntries(updated.variants)
                  .filter(([variant]) => change.weights?.[variant] !== undefined)
                  .map(([variant, view]) => [variant, view.weight]),
          ) as Partial<Record<TypographyVariant, number>>);
    const fontFamily =
        change.fontFamily !== undefined
            ? change.platform && change.platform !== 'web'
                ? (updated.overrides?.[change.platform]?.fontFamily ?? updated.fontFamily)
                : updated.fontFamily
            : undefined;
    return {
        ...styles,
        screens: styles.screens.map((item) => ({
            ...item,
            styles: item.styles.map((style) => {
                if (styleKey(style) !== key) return style;
                // Использование в компонентах ответ изменения не несёт: оно от правки не меняется.
                if (style.screen === updated.screen) return { ...updated, components: style.components };
                return applyChange(
                    style,
                    { weights, fontFamily, platform: change.platform, allPlatforms: change.allPlatforms },
                    updated.screen,
                );
            }),
        })),
    };
};

/** Значения стиля [key] на всех экранах: их технические редакции — базовые редакции правки стиля. */
export const styleValueAddresses = (styles: TypographyStyles | null, key: string): TypographyValueAddress[] =>
    (styles?.screens ?? []).flatMap((item) =>
        item.styles
            .filter((style) => styleKey(style) === key)
            .flatMap((style) =>
                definedEntries(style.variants).flatMap(([, variant]) =>
                    (variant.valueRevisions ?? []).map(({ platform }) => ({ tokenId: variant.tokenId, platform })),
                ),
            ),
    );

/** Технические редакции всех значений токенов стилей из ответа чтения. */
export const styleValueRevisions = (styles: TypographyStyles) =>
    styles.screens.flatMap((item) =>
        item.styles.flatMap((style) =>
            definedEntries(style.variants).flatMap(([, variant]) =>
                (variant.valueRevisions ?? []).map((value) => ({ tokenId: variant.tokenId, ...value })),
            ),
        ),
    );

/** Экран и стиль токена `<экран>.<группа>.<размер>.<начертание>` или `null` вне правила стиля. */
export const parseStyleTokenName = (
    name: string,
): { screen: TypographyScreen; key: string; variant: TypographyVariant } | null => {
    const match = /^(screen-[sml])\.([a-z]+)\.([a-z0-9]+(?:-[a-z0-9]+)*)\.(normal|medium|bold)$/.exec(name);
    return match
        ? {
              screen: match[1] as TypographyScreen,
              key: `${match[2]}.${match[3]}`,
              variant: match[4] as TypographyVariant,
          }
        : null;
};

/** Полное имя токена начертания стиля: `<экран>.<группа>.<размер>.<начертание>`. */
export const styleTokenName = (style: Pick<TypographyStyle, 'screen' | 'group' | 'size'>, variant: TypographyVariant) =>
    `${style.screen}.${style.group}.${style.size}.${variant}`;

/** Число без лишних знаков для поля ввода. */
export const formatNumber = (value: number) => String(Number(value.toFixed(4)));

/** Число из поля ввода: запятая допускается как разделитель; `null` — не число. */
export const parseNumber = (raw: string): number | null => {
    const text = raw.trim().replace(',', '.');
    if (!text) return null;
    const value = Number(text);
    return Number.isFinite(value) ? value : null;
};
