/**
 * Шаблоны по значению вариации (`variationTemplates`) существующих записей `src/data/web-adapter.json`
 * по конфигам sdds-serv из клона plasma.
 *
 * Usage:
 *   npm run web-adapter:variation-templates -- --plasma=<dir> --check
 *   npm run web-adapter:variation-templates -- --plasma=<dir> --write
 *
 * Для каждой пары «свойство + ключ ядра» базового шаблона конфигурации `default` команда берёт значения
 * ключа по значениям вариаций из `packages/sdds-serv/src/components/<X>/<X>.config.ts` (разбор
 * `import:plasma`) и строит шаблоны значений, у которых константы отличаются от базового шаблона; позиции
 * `$n` берутся из записанного базового шаблона. Шаблоны не заводятся (предупреждение), если свойство в
 * сидах базовой ДС задаётся не только в стилях этой вариации (плагин превью получает значения сведёнными
 * и выбрал бы шаблон не того места), если значения вариации нет среди стилей сидов или форма значения
 * другая.
 *
 * Конфигурации, кроме `default` (`<X>.clear.config.ts`, `<X>.hasWrapper.config.ts`), получают свою запись
 * `styles.<конфигурация>` с теми парами, у которых значения sdds-serv не получаются из шаблонов `default`. Позиция
 * `$1` в шаблоне конфигурации — часть значения sdds-serv, совпадающая со значением свойства этой конфигурации в
 * сидах; базовый шаблон записи — самая частая форма по стилям, остальные — шаблоны по значению. Пара, у которой
 * позицию не найти однозначно или значение в сидах задано не в той же вариации, пропускается с предупреждением.
 *
 * `--check` завершается ошибкой, только если записанные шаблоны по значению расходятся с построенными.
 */
import { spawnSync } from 'node:child_process';
import * as fs from 'node:fs';
import * as path from 'node:path';

import { isEntrypoint } from '../src/entrypoint.ts';
import { cliDirectory } from '../src/package-output.ts';
import {
    pairTemplates,
    selectTemplate,
    type VariationTemplates,
    type WebAdapter,
    type WebAdapterStyle,
} from '../src/web-mapping/index.ts';
import { DEFAULT_SEEDS } from './component-seeds.ts';
import { parseConfig, type Parsed } from './import-plasma-component.ts';
import { configurationTemplateFor, variationTemplatesFor } from './variation-templates.ts';

const ADAPTER = path.join(cliDirectory, 'src', 'data', 'web-adapter.json');
/** Вариации состояний sdds-serv: `import:plasma` переносит их в инварианты, вариацией они не становятся. */
const STATE_VARIATIONS = new Set(['disabled', 'readOnly']);

type SeedStyleProps = { prop: string; value?: string | number; token?: string }[];
type SeedAppearance = { name: string; values: Record<string, Record<string, SeedStyleProps>>; invariants?: SeedStyleProps };
type SeedComponent = { name: string; appearances: SeedAppearance[] };

/** Где свойство задаётся в сидах компонента: вариации (с именами их стилей) и инварианты по всем конфигурациям. */
export interface SeedPlaces {
    variations: Map<string, Set<string>>;
    invariant: boolean;
    /** Стили каждой вариации сидов, независимо от свойства. */
    styles: Map<string, Set<string>>;
}

export const seedPlaces = (component: SeedComponent | undefined, property: string): SeedPlaces => {
    const places: SeedPlaces = { variations: new Map(), invariant: false, styles: new Map() };
    for (const appearance of component?.appearances ?? []) {
        if (appearance.invariants?.some((item) => item.prop === property)) places.invariant = true;
        for (const [variation, styles] of Object.entries(appearance.values ?? {})) {
            for (const [style, props] of Object.entries(styles)) {
                if (!places.styles.has(variation)) places.styles.set(variation, new Set());
                places.styles.get(variation)!.add(style);
                if (!props.some((item) => item.prop === property)) continue;
                if (!places.variations.has(variation)) places.variations.set(variation, new Set());
                places.variations.get(variation)!.add(style);
            }
        }
    }
    return places;
};

/** Значения ключа ядра по значениям каждой вариации конфига (без вариаций состояний). */
export const valuesByVariation = (parsed: Parsed, param: string): Map<string, Map<string, string>> => {
    const result = new Map<string, Map<string, string>>();
    for (const variation of parsed.order) {
        if (STATE_VARIATIONS.has(variation)) continue;
        for (const [style, items] of Object.entries(parsed.variations[variation] ?? {})) {
            const value = items.find(([key]) => key === param)?.[1];
            if (value === undefined) continue;
            if (!result.has(variation)) result.set(variation, new Map());
            result.get(variation)!.set(style, value);
        }
    }
    return result;
};

export interface ComponentResult {
    variationTemplates: VariationTemplates;
    warnings: string[];
}

/** Шаблоны по значению конфигурации `default` одного компонента. */
export const buildComponent = (
    name: string,
    style: WebAdapterStyle,
    parsed: Parsed,
    seeds: SeedComponent | undefined,
): ComponentResult => {
    const variationTemplates: VariationTemplates = {};
    const warnings: string[] = [];
    const warn = (text: string) => warnings.push(`${name}: ${text}`);
    for (const [property, params] of Object.entries(style.templates ?? {})) {
        for (const [param, base] of Object.entries(params)) {
            if (!base.includes('$')) continue;
            const built = new Map<string, Record<string, string>>();
            for (const [variation, values] of valuesByVariation(parsed, param)) {
                const { templates, problems } = variationTemplatesFor(base, values);
                problems.forEach((problem) => warn(`${property}.${param} ${variation}.${problem} — разная форма, шаблон не заведён`));
                if (Object.keys(templates).length) built.set(variation, templates);
            }
            if (built.size === 0) continue;
            if (built.size > 1) {
                warn(`${property}.${param}: константы отличаются в вариациях ${[...built.keys()].join(', ')} — шаблоны по значению не заведены`);
                continue;
            }
            const [[variation, templates]] = [...built];
            const places = seedPlaces(seeds, property);
            const elsewhere = [
                ...[...places.variations.keys()].filter((item) => item !== variation),
                ...(places.invariant ? ['инварианты'] : []),
            ];
            if (elsewhere.length) {
                warn(`${property}.${param}: в сидах задаётся ещё в ${elsewhere.join(', ')} — шаблоны по значению ${variation} не заведены`);
                continue;
            }
            const seedStyles = places.styles.get(variation);
            for (const [value, template] of Object.entries(templates)) {
                if (!seedStyles?.has(value)) {
                    warn(`${property}.${param}: значения ${variation}.${value} нет среди стилей сидов — шаблон «${template}» не заведён`);
                    continue;
                }
                const byValue = ((variationTemplates[variation] ??= {})[value] ??= {});
                (byValue[property] ??= {})[param] = template;
            }
        }
    }
    return { variationTemplates, warnings };
};

/** Имя конфигурации сидов по суффиксу файла конфига sdds-serv: `hasWrapper` → `has-wrapper`. */
export const seedConfigurationName = (suffix: string) => suffix.replace(/([a-z0-9])([A-Z])/g, '$1-$2').toLowerCase();

export interface ConfigurationResult {
    /** Запись `styles.<конфигурация>`; `undefined`, если все пары получаются из шаблонов `default`. */
    style?: WebAdapterStyle;
    warnings: string[];
}

/**
 * Запись конфигурации `configuration` компонента: пары базовых шаблонов `default` (с уже построенными шаблонами по
 * значению), у которых значения конфига sdds-serv `parsed` этой конфигурации не получаются подстановкой значений
 * её сидов в выбранный шаблон `default`.
 */
export const buildConfiguration = (
    name: string,
    configuration: string,
    defaultStyle: WebAdapterStyle,
    parsed: Parsed,
    appearance: SeedAppearance,
): ConfigurationResult => {
    const warnings: string[] = [];
    const warn = (text: string) => warnings.push(`${name} (${configuration}): ${text}`);
    const templates: Record<string, Record<string, string>> = {};
    const variationTemplates: VariationTemplates = {};
    // `onlyNumbers`: пара без шаблона default берётся, только если в сидах число; составное значение строкой или токен
    // генератор выводит как есть, и шаблон ему не нужен.
    const pair = (
        property: string,
        param: string,
        base: string,
        byVariation: ReturnType<typeof pairTemplates>['byVariation'],
        onlyNumbers = false,
    ) => {
            if (onlyNumbers) {
                const seeded = Object.values(appearance.values ?? {}).flatMap((styles) =>
                    Object.values(styles).flatMap((props) => props.filter((item) => item.prop === property)),
                );
                if (!seeded.length || seeded.some((item) => item.token !== undefined || !/^-?\d+(\.\d+)?$/.test(String(item.value ?? '')))) return;
            }
            const byStyle = valuesByVariation(parsed, param);
            if (byStyle.size === 0) return;
            if (byStyle.size > 1) {
                warn(`${property}.${param}: задаётся в вариациях ${[...byStyle.keys()].join(', ')} — шаблоны конфигурации не заведены`);
                return;
            }
            const [[variation, values]] = [...byStyle];
            const seedVariations = Object.entries(appearance.values ?? {})
                .filter(([, styles]) => Object.values(styles).some((props) => props.some((item) => item.prop === property)))
                .map(([seedVariation]) => seedVariation);
            const inInvariants = appearance.invariants?.some((item) => item.prop === property) ?? false;
            if (inInvariants || seedVariations.some((item) => item !== variation)) {
                warn(`${property}.${param}: в сидах задаётся не только в ${variation} — шаблоны конфигурации не заведены`);
                return;
            }
            const candidates = new Map<string, string>();
            for (const [value, raw] of values) {
                const seed = appearance.values?.[variation]?.[value]?.find((item) => item.prop === property);
                const selected = selectTemplate(base, byVariation, { [variation]: value })!;
                if (!seed) {
                    warn(`${property}.${param}: у ${variation}.${value} нет значения в сидах — шаблоны конфигурации не заведены`);
                    return;
                }
                if (seed.value === undefined || seed.token !== undefined) {
                    warn(`${property}.${param}: у ${variation}.${value} в сидах токен, а не число — шаблоны конфигурации не заведены`);
                    return;
                }
                const { template, problem } = configurationTemplateFor(selected, raw, `${seed.value}px`);
                if (problem) {
                    warn(`${property}.${param} ${variation}.${value}: ${problem} — шаблоны конфигурации не заведены`);
                    return;
                }
                candidates.set(value, template!);
            }
            const sameAsDefault = [...candidates].every(
                ([value, template]) => template === selectTemplate(base, byVariation, { [variation]: value }),
            );
            if (sameAsDefault) return;
            const counts = new Map<string, number>();
            for (const template of candidates.values()) counts.set(template, (counts.get(template) ?? 0) + 1);
            const ownBase = [...counts].sort((left, right) => right[1] - left[1])[0][0];
            (templates[property] ??= {})[param] = ownBase;
            for (const [value, template] of candidates) {
                if (template === ownBase) continue;
                const byValue = ((variationTemplates[variation] ??= {})[value] ??= {});
                (byValue[property] ??= {})[param] = template;
            }
    };
    const withDefault = new Set<string>();
    for (const [property, params] of Object.entries(defaultStyle.templates ?? {})) {
        for (const param of Object.keys(params)) {
            withDefault.add(param);
            const { base, byVariation } = pairTemplates(defaultStyle, property, param);
            if (base?.includes('$')) pair(property, param, base, byVariation);
        }
    }
    // Составные значения, которые задаёт только эта конфигурация (Range clear `embedIconButtonPadding`): без шаблона
    // default генератор вывел бы одно число. Свойство билдера — с именем ключа ядра, если оно есть в сидах конфигурации.
    const seedProps = new Set(
        Object.values(appearance.values ?? {}).flatMap((styles) => Object.values(styles).flatMap((props) => props.map((item) => item.prop))),
    );
    const onlyHere = new Set(
        parsed.order
            .filter((variation) => !STATE_VARIATIONS.has(variation))
            .flatMap((variation) =>
                Object.values(parsed.variations[variation] ?? {}).flatMap((items) =>
                    items.filter(([, raw]) => raw.trim().split(/\s+/).length > 1).map(([key]) => key),
                ),
            ),
    );
    for (const param of [...onlyHere].sort()) {
        if (withDefault.has(param) || !seedProps.has(param)) continue;
        pair(param, param, '$1', undefined, true);
    }
    if (Object.keys(templates).length === 0) return { warnings };
    return {
        style: { templates, ...(Object.keys(variationTemplates).length ? { variationTemplates } : {}) },
        warnings,
    };
};

/** Суффиксы конфигов sdds-serv компонента, кроме `default`: `<X>.<суффикс>.config.ts(x)`. */
const configurationSuffixes = (plasma: string, name: string) => {
    const dir = path.join(plasma, 'packages', 'sdds-serv', 'src', 'components', name);
    if (!fs.existsSync(dir)) return [];
    return fs
        .readdirSync(dir)
        .map((file) => new RegExp(`^${name}\\.([A-Za-z]+)\\.config\\.tsx?$`).exec(file)?.[1])
        .filter((suffix): suffix is string => Boolean(suffix))
        .sort();
};

/** Конфиг sdds-serv компонента: `<X>.config.ts(x)` или с суффиксом (`clear`). */
const configFile = (plasma: string, name: string, suffix = '') =>
    ['ts', 'tsx']
        .map((ext) => path.join(plasma, 'packages', 'sdds-serv', 'src', 'components', name, `${name}${suffix}.config.${ext}`))
        .find((file) => fs.existsSync(file));

const main = () => {
    const args = process.argv.slice(2);
    const plasmaArg = args.find((arg) => arg.startsWith('--plasma='))?.slice('--plasma='.length);
    const write = args.includes('--write');
    const check = args.includes('--check');
    if (!plasmaArg || write === check) {
        console.error('Usage: web-adapter:variation-templates -- --plasma=<plasma dir> (--check | --write)');
        process.exit(2);
    }
    const plasma = path.resolve(plasmaArg.replace(/^~/, process.env.HOME ?? '~'));
    if (!fs.existsSync(path.join(plasma, 'packages', 'sdds-serv'))) {
        console.error(`В ${plasma} нет packages/sdds-serv: укажите клон plasma в --plasma`);
        process.exit(2);
    }
    const commit = spawnSync('git', ['-C', plasma, 'rev-parse', 'HEAD'], { encoding: 'utf8' }).stdout.trim() || 'неизвестен';
    console.log(`plasma: ${plasma} @ ${commit}`);

    const adapter = JSON.parse(fs.readFileSync(ADAPTER, 'utf8')) as WebAdapter;
    const seeds = JSON.parse(fs.readFileSync(DEFAULT_SEEDS, 'utf8')) as { components: SeedComponent[] };
    const warnings: string[] = [];
    const mismatches: string[] = [];
    let total = 0;
    let configurationTotal = 0;
    for (const entry of adapter) {
        const style = entry.styles?.default;
        const file = configFile(plasma, entry.name);
        if (!style?.templates) continue;
        if (!file) {
            if (style.variationTemplates) mismatches.push(`${entry.name}: есть шаблоны по значению, но нет конфига sdds-serv`);
            continue;
        }
        const seedComponent = seeds.components.find((component) => component.name === entry.name);
        const result = buildComponent(entry.name, style, parseConfig(file), seedComponent);
        warnings.push(...result.warnings);
        const built = result.variationTemplates;
        const count = Object.values(built).flatMap((values) => Object.values(values).flatMap((props) => Object.values(props).flatMap(Object.keys))).length;
        total += count;
        if (JSON.stringify(built) !== JSON.stringify(style.variationTemplates ?? {})) {
            mismatches.push(`${entry.name}: шаблонов по значению ${count}, записано иначе`);
        }
        if (write) {
            if (count) style.variationTemplates = built;
            else delete style.variationTemplates;
        }
        // Конфигурации, кроме default: строятся по шаблонам default с уже построенными шаблонами по значению.
        const withValues: WebAdapterStyle = { ...style, ...(count ? { variationTemplates: built } : {}) };
        for (const suffix of configurationSuffixes(plasma, entry.name)) {
            const configuration = seedConfigurationName(suffix);
            const appearance = seedComponent?.appearances.find((item) => item.name === configuration);
            if (!appearance) {
                warnings.push(`${entry.name}: конфигурации ${configuration} (${suffix}) нет в сидах — пропущена`);
                continue;
            }
            const own = buildConfiguration(entry.name, configuration, withValues, parseConfig(configFile(plasma, entry.name, `.${suffix}`)!), appearance);
            warnings.push(...own.warnings);
            const ownCount = own.style
                ? Object.values(own.style.templates ?? {}).flatMap(Object.keys).length +
                  Object.values(own.style.variationTemplates ?? {}).flatMap((values) => Object.values(values).flatMap((props) => Object.values(props).flatMap(Object.keys))).length
                : 0;
            configurationTotal += ownCount;
            if (JSON.stringify(own.style ?? null) !== JSON.stringify(entry.styles?.[configuration] ?? null)) {
                mismatches.push(`${entry.name}: шаблонов конфигурации ${configuration} ${ownCount}, записано иначе`);
            }
            if (write) {
                if (own.style) entry.styles = { ...entry.styles, [configuration]: own.style };
                else if (entry.styles) delete entry.styles[configuration];
            }
        }
    }
    warnings.forEach((warning) => console.log(`  ! ${warning}`));
    console.log(`шаблонов по значению: ${total}, шаблонов конфигураций: ${configurationTotal}, предупреждений: ${warnings.length}`);
    if (write) {
        fs.writeFileSync(ADAPTER, JSON.stringify(adapter, null, 4));
        console.log(`записано: ${path.relative(process.cwd(), ADAPTER)}`);
        return;
    }
    if (mismatches.length) {
        mismatches.forEach((mismatch) => console.error(`  ✗ ${mismatch}`));
        console.error('Шаблоны расходятся с конфигами sdds-serv: запустите с --write');
        process.exit(1);
    }
    console.log('Шаблоны по значению и конфигураций совпадают с конфигами sdds-serv');
};

if (isEntrypoint(import.meta.url)) main();
