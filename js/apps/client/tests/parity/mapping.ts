import { includeArg } from './conditions.ts';
import type { BuilderArg, BuilderComponentModel, Finding, PairMapping, PointArgs, StoryArgType, StoryMeta } from './types.ts';

/** Ключ сравнения имён: подписи билдера (`Has divider`) и имена аргументов (`hasDivider`) дают один ключ. */
export const nameKey = (name: string) => name.toLowerCase().replace(/[^a-z0-9а-яё]/g, '');

/** Псевдонимы протокола превью: имя аргумента story плагина → имя пропа. */
const PROTOCOL_ALIASES: Readonly<Record<string, string>> = { storyvariant: 'variant', storyappearance: 'appearance' };

/** Ключ аргумента билдера с обратным переводом псевдонимов протокола. */
export const builderArgKey = (label: string) => {
    const key = nameKey(label);
    return nameKey(PROTOCOL_ALIASES[key] ?? key);
};

const APPEARANCE = 'appearance';

/** Сопоставляет историю Storybook и story плагина; несопоставленное и системные причины — находки. */
export function mapPair(
    component: string,
    story: StoryMeta,
    builder: BuilderComponentModel,
    pluginStory: string,
    fixed: Readonly<PointArgs> = {},
): PairMapping {
    // Закреплённые аргументы — исходные значения истории: находки сопоставления считаются от них.
    story = { ...story, initialArgs: { ...story.initialArgs, ...fixed } };
    const fixedKeys = new Map(Object.keys(fixed).map((name) => [nameKey(name), name]));
    const findings: Finding[] = [];
    const add = (finding: Omit<Finding, 'component' | 'story'>) =>
        findings.push({ ...finding, component, story: story.storyId });
    const argByKey = new Map(story.argTypes.map((argType) => [nameKey(argType.name), argType]));
    const used = new Set<string>();

    // Вариации: аргумент Storybook с тем же именем, стили — общие значения.
    const variationArgs: Record<string, string | undefined> = {};
    const variationStyles: Record<string, string[]> = {};
    const baseArgs: PointArgs = {};
    for (const [variation, styles] of Object.entries(builder.variations)) {
        const builderDefault = builder.defaults[variation] ?? styles[0];
        const argType = argByKey.get(nameKey(variation));
        const pinnedName = fixedKeys.get(nameKey(variation));
        const pinned = pinnedName === undefined ? undefined : String(fixed[pinnedName]);
        if (pinned !== undefined && styles.includes(pinned)) {
            // Закреплённый стиль вариации: один на всех точках, в Storybook — тот же аргумент.
            variationArgs[variation] = argType?.name;
            variationStyles[variation] = [pinned];
            if (argType) {
                used.add(argType.name);
                baseArgs[argType.name] = pinned;
            }
            continue;
        }
        if (!argType) {
            variationArgs[variation] = undefined;
            variationStyles[variation] = builderDefault ? [builderDefault] : [];
            add({
                kind: 'variation-missing-in-storybook',
                subject: variation,
                detail: `Вариации нет в аргументах истории; сравнивается только стиль по умолчанию «${builderDefault}»`,
            });
            continue;
        }
        used.add(argType.name);
        variationArgs[variation] = argType.name;
        const storyStyles = argType.options ?? styles;
        for (const style of storyStyles.filter((style) => !styles.includes(style))) {
            add({ kind: 'style-missing-in-builder', subject: `${variation}=${style}`, detail: 'Стиль есть только в Storybook' });
        }
        for (const style of styles.filter((style) => !storyStyles.includes(style))) {
            add({ kind: 'style-missing-in-storybook', subject: `${variation}=${style}`, detail: 'Стиль есть только в билдере' });
        }
        const common = styles.filter((style) => storyStyles.includes(style));
        const initial = story.initialArgs[argType.name];
        const start = typeof initial === 'string' && common.includes(initial) ? initial : (builderDefault ?? common[0]);
        if (start !== undefined) {
            variationStyles[variation] = [start, ...common.filter((style) => style !== start)];
            baseArgs[argType.name] = start;
        } else {
            variationStyles[variation] = [];
        }
    }

    // Оформления: конфигурации билдера и аргумент `appearance` Storybook.
    const appearanceArg = story.argTypes.find(({ name }) => name === APPEARANCE);
    const configurations = builder.configurations.length ? builder.configurations : ['default'];
    let appearances = [configurations[0] ?? 'default'];
    if (appearanceArg) {
        used.add(APPEARANCE);
        const storyAppearances = appearanceArg.options ?? [];
        appearances = configurations.filter((name) => storyAppearances.includes(name));
        if (!appearances.length) appearances = [configurations[0] ?? 'default'];
        if (appearances.length > 1) {
            add({
                kind: 'appearance-not-passed',
                subject: APPEARANCE,
                detail:
                    'Storybook выбирает компонент оформления пропом appearance, а превью билдера передаёт только ' +
                    'токены конфигурации: точки других оформлений расходятся по этой причине',
            });
        }
    }
    const initialAppearance = story.initialArgs[APPEARANCE];
    const defaultAppearance =
        typeof initialAppearance === 'string' && appearances.includes(initialAppearance)
            ? initialAppearance
            : (appearances[0] ?? 'default');
    if (appearanceArg) baseArgs[APPEARANCE] = defaultAppearance;

    // Пропсы и прочие аргументы story.
    const builderByKey = new Map(builder.args.map((arg) => [builderArgKey(arg.label), arg]));
    const builderArgs: Record<string, BuilderArg> = {};
    const props: StoryArgType[] = [];
    for (const argType of story.argTypes) {
        if (used.has(argType.name)) continue;
        const builderArg = builderByKey.get(nameKey(argType.name));
        if (!builderArg) {
            if (argType.kind !== 'other') {
                add({
                    kind: 'prop-missing-in-builder',
                    subject: argType.name,
                    detail: argType.condition ? 'Условный проп Storybook недоступен в story билдера' : 'Пропа нет в story билдера',
                });
            }
            continue;
        }
        builderArgs[argType.name] = builderArg;
        builderByKey.delete(nameKey(argType.name));
        if (argType.kind !== 'other' && !(argType.name in fixed)) props.push(argType);
        // Аргумент без исходного значения Storybook не передаёт: в билдере это пустой текст или выключенный флаг.
        const declared = story.initialArgs[argType.name];
        const initial =
            declared !== undefined ? declared : builderArg.kind === 'text' ? '' : builderArg.kind === 'boolean' ? false : undefined;
        if (initial !== undefined && initial !== builderArg.value && !(argType.name in fixed)) {
            add({
                kind: 'default-differs',
                subject: argType.name,
                detail: `Storybook: ${JSON.stringify(initial)}, билдер: ${JSON.stringify(builderArg.value)}; точки выровнены по Storybook`,
            });
        }
        baseArgs[argType.name] = initial !== undefined ? (initial as PointArgs[string]) : builderArg.value;
    }
    for (const arg of builderByKey.values()) {
        if (arg.kind === 'text') {
            // Текст, которого нет в истории Storybook, там не выводится: в билдере он очищается.
            builderArgs[arg.name] = arg;
            baseArgs[arg.name] = '';
            if (arg.value !== '') {
                add({ kind: 'prop-missing-in-storybook', subject: arg.label, detail: `Текст «${String(arg.value)}» есть только в story билдера; точки сравниваются с пустым` });
            }
            continue;
        }
        add({ kind: 'prop-missing-in-storybook', subject: arg.label, detail: 'Аргумент есть только в story билдера' });
    }

    // Аргументы, которые Storybook при исходных значениях скрывает, а билдер передаёт всегда.
    const startArgs = { ...story.initialArgs, ...baseArgs };
    for (const argType of story.argTypes) {
        if (!builderArgs[argType.name] || includeArg(argType.condition, startArgs)) continue;
        add({
            kind: 'hidden-arg-passed',
            subject: argType.name,
            detail: `Storybook не передаёт аргумент при ${JSON.stringify(argType.condition)}, story билдера передаёт его значение`,
        });
    }

    return {
        component,
        storybookStory: story.storyId,
        pluginStory,
        variationArgs,
        variationStyles,
        appearances,
        defaultAppearance,
        props,
        baseArgs,
        builderArgs,
        argTypes: story.argTypes,
        findings,
    };
}

