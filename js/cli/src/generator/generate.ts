import fs from 'fs-extra';
import path from 'path';

import {
    createComponent,
    createConditionalComponent,
    createEmptyComponent,
    createGenericComponent,
    createComponentConfig,
    createComponentIndex,
    assertWrapperExports,
    assertExportsWrapperConfig,
    createCompositeIndex,
    createAppearanceWrapper,
    getAppearanceConfigFile,
    createPackageJSON,
    createRootIndex,
} from './creators/index.ts';

import { BaseFileStructure, ComponentManifest, ComponentsFiles } from './types/index.ts';
import { Config, Meta } from './componentBuilder/index.ts';
import { getPlasmaConfigName, resolveNpmPackageScope } from './utils/index.ts';
import { appearanceConfigFile, assertDistinctAppearances } from './utils/appearanceName.ts';

/**
 * Служебные файлы заготовки хранятся без точки: npm не включает `.gitignore` и `.npmrc` в опубликованный
 * генератор, а вложенный `.npmignore` исключил бы `tsconfig.json` заготовки. Имя с точкой
 * возвращается при копировании в пакет.
 */
const TEMPLATE_DOTFILES: Record<string, string> = {
    gitignore: '.gitignore',
    npmignore: '.npmignore',
    npmrc: '.npmrc',
};

export const generateBaseFileStructure = async ({
    pathToDir,
    packageName,
    packageVersion,
    coreVersion,
    hasComponents,
    hasTheme = true,
}: BaseFileStructure) => {
    // Scope проверяется до очистки каталога: неверная переменная не должна стирать прошлый результат.
    const packageScope = resolveNpmPackageScope();

    // Полностью очищаем прошлый результат: иначе остаются старые node_modules/package-lock.json
    // и `npm install` при сборке подтягивает устаревшую версию @salutejs/plasma-new-hope.
    await fs.remove(pathToDir);
    await fs.mkdir(pathToDir, { recursive: true });

    const constantsDir = path.join(import.meta.dirname, 'constants');
    await fs.copy(constantsDir, pathToDir);
    for (const [stored, name] of Object.entries(TEMPLATE_DOTFILES)) {
        await fs.move(path.join(pathToDir, stored), path.join(pathToDir, name), { overwrite: true });
    }

    const packageJSON = createPackageJSON({
        packageName,
        packageVersion,
        coreVersion,
        hasComponents,
        hasTheme,
        packageScope,
    });
    await fs.writeFile(`${pathToDir}/package.json`, packageJSON);

    await fs.mkdir(`${pathToDir}/src`, { recursive: true });
};

/**
 * Файлы одного компонента в папке `pathToComponent`.
 *
 * Компонент с несколькими appearance (Tabs: horizontal и vertical, поле `appearances` манифеста)
 * получает конфиг темы на каждый appearance в подпапке (`horizontal/HorizontalTabs.config.ts`) и
 * обёртку `<Name>.tsx`, выбирающую базовый конфиг ядра по пропу. Остальные — один файл конфига
 * на appearance и `<Name>.ts`.
 */
/** Ни свойств в API, ни значений в конфигах: генерировать нечего, кроме обёртки. */
const isEmptyComponent = (meta: Meta) =>
    (meta.sources.api ?? []).length === 0 &&
    meta.sources.configs.every(
        ({ config }) =>
            (config.invariantProps ?? []).length === 0 &&
            (config.variations ?? []).every((variation) => (variation.styles ?? []).length === 0),
    );

const manifests = new Map<string, Promise<ComponentManifest>>();

/**
 * Манифест из папки шаблонов; отсутствие файла — базовый шаблон и имена по умолчанию. Шаблоны входят в пакет
 * генератора и во время работы не меняются, поэтому манифест читается один раз.
 */
const readComponentManifest = (componentName: string): Promise<ComponentManifest> => {
    const known = manifests.get(componentName);
    if (known) return known;
    const file = path.join(import.meta.dirname, 'templates', componentName, 'component.json');
    const manifest = fs.pathExists(file).then((exists) => (exists ? fs.readJson(file) : {}));
    manifests.set(componentName, manifest);
    return manifest;
};

/**
 * Спецификация рантайм-пропсов конфигурации; `null`, если в API-мете компонента рантайм-пропа нет. Значение вне
 * списка меты в правила не попадает — генератор предупреждает с компонентом, свойством и значением.
 */
const runtimeSpecOf = (componentName: string, config: Config, appearance?: string) => {
    const spec = config.getRuntimeSpec();
    for (const { property, value } of spec?.skipped ?? []) {
        const allowed = spec?.keys[property]?.values.join(', ');
        console.warn(
            `${componentName}${appearance ? ` (${appearance})` : ''}: value "${value}" of runtime prop ${property} is ` +
                `${allowed ? `not in the API meta list (${allowed})` : 'not a runtime prop of the API meta'}; skipped.`,
        );
    }
    return spec;
};

const writeComponentFiles = async (pathToComponent: string, componentMeta: Meta) => {
    const componentName = componentMeta.name;
    const manifest = await readComponentManifest(componentName);
    assertWrapperExports(componentName, manifest, await hasWrapperTemplate(componentName));
    assertExportsWrapperConfig(
        componentName,
        manifest,
        componentMeta.sources.configs.map(({ name }) => name),
        isEmptyComponent(componentMeta),
    );
    const componentDescription = componentMeta.description;
    // Модель конфигурации строится один раз на appearance и только при обращении: у пустого компонента её нет,
    // а правила рантайм-пропсов и конфиг темы берут одну и ту же модель.
    const configs = componentMeta.sources.configs.map((item) => {
        let built: Config | undefined;
        return {
            ...item,
            get config() {
                return (built ??= new Config(componentMeta, item.id));
            },
        };
    });
    const names = configs.map(({ name }) => name);
    // Совпадающие идентификаторы останавливают генерацию до записи файлов: иначе один конфиг перезапишет другой.
    assertDistinctAppearances(componentName, names);

    // Несколько appearance (Tabs): на каждый — свой файл конфига темы в подпапке и обёртка,
    // выбирающая базовый конфиг ядра по пропу из манифеста.
    if (manifest.appearances && 'prop' in manifest.appearances) {
        const runtimeSpecs = configs.map(({ config, name }) => runtimeSpecOf(componentName, config, name));
        for await (const { config, name } of configs) {
            await fs.mkdir(`${pathToComponent}/${name}`, { recursive: true });
            const componentConfig = createComponentConfig(componentName, config, manifest.coreTokensExport, manifest.breakpointView);
            await fs.writeFile(`${pathToComponent}/${getAppearanceConfigFile(name, componentName)}.ts`, componentConfig);
        }
        const wrapper = createAppearanceWrapper(componentName, componentDescription, manifest.appearances, names, runtimeSpecs);
        await fs.writeFile(`${pathToComponent}/${componentName}.tsx`, wrapper);
        return;
    }

    // Один базовый конфиг ядра и выбор appearance пропом (Range): обёртка через
    // `createConditionalComponent`, конфиги темы по прежней схеме `<X>.config.ts` / `<X>.<имя>.config.ts`.
    const conditional = Boolean(manifest.appearances && 'conditional' in manifest.appearances) || configs.length > 1;

    // Компонент без единого значения в ДС (Image, AvatarGroup в sdds-serv): обёртка над базовым
    // конфигом ядра без локального конфига. Пустой конфиг писать нельзя: `mergeConfig` ядра
    // подменяет `variations` целиком, и пустой объект отключил бы все вариации ядра.
    if (isEmptyComponent(componentMeta)) {
        await fs.writeFile(
            `${pathToComponent}/${componentName}.ts`,
            createEmptyComponent(
                componentName,
                componentDescription,
                manifest.coreConfigExport,
                manifest,
                componentMeta.sources.runtimeProps?.length ? runtimeSpecOf(componentName, new Config(componentMeta)) : null,
            ),
        );
        return;
    }

    const runtimeSpecs = configs.map(({ config, name }) =>
        runtimeSpecOf(componentName, config, configs.length > 1 ? name : undefined),
    );

    // Соседи без конфига темы (ToolbarDivider, DrawerContent): пустые обёртки рядом с компонентом.
    for await (const sibling of manifest.siblings ?? []) {
        await fs.writeFile(`${pathToComponent}/${sibling.name}.ts`, createEmptyComponent(sibling.name, '', sibling.coreConfigExport));
    }

    // Обёртку, которую нельзя вывести из данных (Toast с HOC, Steps с фабрикой конфига),
    // держит шаблон `templates/<X>/<X>.tsx`: он копируется вместе с остальными шаблонами.
    if (await hasWrapperTemplate(componentName)) {
        // конфиги темы всё равно пишутся ниже; правил рантайм-пропсов шаблон не получает
        if (runtimeSpecs.some(Boolean)) {
            console.warn(
                `${componentName}: the wrapper comes from the manual template templates/${componentName}, ` +
                    'its runtime props from the API meta get no rules from the configuration.',
            );
        }
    } else if (manifest.generic) {
        await fs.writeFile(
            `${pathToComponent}/${componentName}.tsx`,
            createGenericComponent(
                componentName,
                componentDescription,
                manifest.coreConfigExport,
                manifest.generic,
                names,
                runtimeSpecs,
            ),
        );
    } else if (conditional) {
        await fs.writeFile(
            `${pathToComponent}/${componentName}.ts`,
            createConditionalComponent(
                componentName,
                componentDescription,
                names,
                getPlasmaConfigName(componentName, manifest.coreConfigExport),
                runtimeSpecs,
            ),
        );
    } else {
        await fs.writeFile(
            `${pathToComponent}/${componentName}.ts`,
            createComponent(componentName, componentDescription, manifest.coreConfigExport, manifest, runtimeSpecs[0]),
        );
    }

    for await (const { config, name } of configs) {
        const componentConfig = createComponentConfig(componentName, config, manifest.coreTokensExport, manifest.breakpointView);
        await fs.writeFile(`${pathToComponent}/${appearanceConfigFile(componentName, name)}.ts`, componentConfig);
    }
};

const wrapperTemplateFile = async (componentName: string) => {
    const dir = path.join(import.meta.dirname, 'templates', componentName);
    for (const ext of ['tsx', 'ts']) {
        if (await fs.pathExists(path.join(dir, `${componentName}.${ext}`))) return `${componentName}.${ext}`;
    }
    return null;
};
const hasWrapperTemplate = async (componentName: string) => Boolean(await wrapperTemplateFile(componentName));

/**
 * Дополнительные файлы компонента, которые не выводятся из данных (TabsController у Tabs,
 * шаблон обёртки Toast). Возвращает имена файлов для `export *` в index.ts, без самой обёртки.
 */
const copyComponentTemplates = async (pathToComponent: string, componentName: string) => {
    const templatesDir = path.join(import.meta.dirname, 'templates', componentName);
    if (!(await fs.pathExists(templatesDir))) {
        return [];
    }
    const wrapper = await wrapperTemplateFile(componentName);
    const files = (await fs.readdir(templatesDir)).filter((file) => /\.tsx?$/.test(file));
    for await (const file of files) {
        await fs.copy(path.join(templatesDir, file), path.join(pathToComponent, file));
    }
    return files.filter((file) => file !== wrapper).map((file) => file.replace(/\.tsx?$/, ''));
};

export const generateComponentsFiles = async ({ pathToDir, componentsMeta: allMeta, hasTheme = true }: ComponentsFiles) => {
    // Компонент, обёртка которого берёт данные из темы (ViewContainer), без темы в пакете не собрался бы.
    const componentsMeta: Meta[] = [];
    for await (const meta of allMeta) {
        if (!hasTheme && (await readComponentManifest(meta.name)).requiresTheme) {
            console.warn(`Skipped ${meta.name}: it needs the theme of the package, generate it together with the theme (generate:ds).`);
            continue;
        }
        componentsMeta.push(meta);
    }

    if (componentsMeta.length === 0) {
        await fs.writeFile(`${pathToDir}/src/index.ts`, createRootIndex([]));
        return;
    }

    const metaByName = new Map(componentsMeta.map((meta) => [meta.name, meta]));
    // Дочерние компоненты (compose) живут в папке родителя и не экспортируются с корня отдельно.
    const childNames = new Set(
        componentsMeta.flatMap((meta) => (meta.deps ?? []).filter((dep) => dep.type === 'compose').map((dep) => dep.childName)),
    );
    const topLevel = componentsMeta.filter((meta) => !childNames.has(meta.name));

    const rootIndex = createRootIndex(topLevel.map((meta) => meta.name));
    await fs.writeFile(`${pathToDir}/src/index.ts`, rootIndex);

    for await (const componentMeta of topLevel) {
        const componentName = componentMeta.name;
        const pathToComponent = `${pathToDir}/src/components/${componentName}`;

        await fs.mkdir(pathToComponent, { recursive: true });
        await writeComponentFiles(pathToComponent, componentMeta);

        const children = (componentMeta.deps ?? [])
            .filter((dep) => dep.type === 'compose' && dep.childName && metaByName.has(dep.childName))
            .sort((a, b) => (a.order ?? 0) - (b.order ?? 0))
            .map((dep) => dep.childName as string);

        if (children.length === 0) {
            const extras = await copyComponentTemplates(pathToComponent, componentName);
            await fs.writeFile(
                `${pathToComponent}/index.ts`,
                createComponentIndex(componentName, await readComponentManifest(componentName), extras),
            );
            continue;
        }

        for await (const childName of children) {
            await writeComponentFiles(pathToComponent, metaByName.get(childName)!);
        }
        const extras = await copyComponentTemplates(pathToComponent, componentName);
        await fs.writeFile(
            `${pathToComponent}/index.ts`,
            createCompositeIndex(
                componentName,
                children,
                extras,
                await readComponentManifest(componentName),
                Object.fromEntries(await Promise.all(children.map(async (name) => [name, await readComponentManifest(name)]))),
            ),
        );
    }
};
