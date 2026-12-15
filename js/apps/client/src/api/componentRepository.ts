import { isPublicDsRead } from './dsReadBoundary';
import {
    componentCoreRelease,
    componentCoreSelectionRevision,
    requireSameComponentCore,
    requireSameCoreSelectionRevision,
    retryComponentCoreRead,
} from './componentCoreContext';
import { isAxiosError, type AxiosRequestConfig } from 'axios';
import { authService } from './authService';
import { http } from './http';
import { readEditor, invalidateEditorReads } from './editorReads';
import type { Meta } from '../controllers/componentBuilder/type';
import { styleReferenceErrorMessage, type StyleReferenceInput } from '../controllers/componentBuilder/styleReference';
import { componentChanges, type ComponentChange } from './componentAutosave';
import type {
    EditorContextKey,
    TokenDefinitionDto,
    ComponentDto,
    DesignSystemComponentDto,
    AppearanceDto,
    ComponentPropertyDto,
    ComponentVariationDto,
    ComponentStyleDto,
    AppearanceVariationDto,
    AppearanceVariationValueDto,
    ComponentStateDto,
    ComponentStateSetDto,
    PropertyValueDto,
    ComponentConfigPropertyDto,
    ComponentConfigDto,
    ComponentConfigExportDto,
    ComponentEditorBundleDto,
    PendingComponentMutation,
} from './editorContracts';
import { apiRoot, parseMutationMetadata, readRequest, variationReadRequest } from './editorHttp';
import { isComponentEditorEnabled } from '../utils/featureFlags';
import { AutosaveRejection, isStateRejection, isUnknownIconError, stateRejection } from './autosaveHttp';
import { hasConfiguration, markComposeComponents } from '../composePreview';
import { camelToKebab } from '../utils/text';
import { resolveStateId, stateSupportOf } from './componentStates';
import {
    collectDependencies,
    enrichApi,
    variationNamesByProperty,
    composeParamsByProperty,
    deprecationsByProperty,
    webParamsByProperty,
    type ComponentDependencyDto,
    type PropertyPlatformParamDto,
    type PropertyVariationDto,
} from './componentModelEnrichment';

const unwrapValue = (value: unknown): unknown => (Array.isArray(value) && value.length === 1 ? value[0] : value);

const normalizeComponentName = (name: string) => name.replace(/[-_\s]/g, '').toLowerCase();

const applySequentially = async <T>(items: T[], apply: (item: T) => Promise<void>) => {
    for (const item of items) await apply(item);
};

const legacyScalar = (value: unknown): string | number | undefined => {
    const unwrapped = unwrapValue(value);
    if (['string', 'number'].includes(typeof unwrapped)) return unwrapped as string | number;
    return unwrapped == null ? undefined : JSON.stringify(unwrapped);
};

const toLegacyComponentConfig = (
    config: ComponentConfigDto,
    propertyByName: Map<string, ComponentPropertyDto>,
    variationByName: Map<string, ComponentVariationDto>,
    stylesByVariation: Map<string, ComponentStyleDto[]>,
): Meta['sources']['configs'][number]['config'] => {
    // Выгрузка для редактора несёт ID вариаций и стилей: имя оси и значения может быть отображаемым только в этой
    // конфигурации, а одноимённые оси разных конфигураций — разными вариациями. Без ID остаётся поиск по имени.
    const axisByName = new Map(config.variations.map((axis) => [axis.name, axis]));
    const property = (name: string, value: ComponentConfigPropertyDto) => ({
        id: value.id ?? propertyByName.get(name)?.id ?? name,
        value: legacyScalar(value.default ?? value.value),
        adjustment: legacyScalar(value.adjustment),
        alpha: value.alpha == null ? undefined : Number(unwrapValue(value.alpha)),
        states: value.states?.map((state) => ({
            state: state.state as never,
            value: legacyScalar(state.value)?.toString(),
            alpha: state.alpha == null ? undefined : Number(unwrapValue(state.alpha)),
        })),
    });
    const variations = config.variations.map((axis) => {
        const variation = variationByName.get(axis.name) ?? variationByName.get(axis.id);
        const variationId = axis.variationId ?? variation?.id ?? axis.id;
        const styles = stylesByVariation.get(variationId) ?? [];
        return {
            id: variationId,
            name: axis.name,
            // Значение с `targets` — пересечение со стилями других вариаций, а не отдельный стиль.
            styles: axis.values
                .filter((value) => !value.targets?.length)
                .map((value) => ({
                    id: value.styleId ?? styles.find((style) => style.name === value.name)?.id ?? value.name,
                    name: value.name,
                    intersections: null,
                    props: Object.entries(value.properties).map(([name, item]) => property(name, item)),
                })),
        };
    });
    // Пересечение — значение стиля-владельца с `targets`: остальные стили сочетания по осям выгрузки и именам значений.
    const styleIdOf = (axisId: string, name: string) =>
        variations[config.variations.findIndex((item) => item.id === axisId)]?.styles.find(
            (style) => style.name === name,
        )?.id;
    const combinations = config.variations.flatMap((axis, index) =>
        axis.values.flatMap((value) => {
            const owner = variations[index].styles.find(
                (style) => style.id === value.styleId || style.name === value.name,
            )?.id;
            return (value.targets ?? []).flatMap((target) => {
                const others = target.properties.map((item) => styleIdOf(item.id, String(unwrapValue(item.value))));
                if (!owner || others.some((id) => !id)) {
                    console.warn(`Пересечение ${axis.name}: ${value.name} не сопоставлено со стилями`, target);
                    return [];
                }
                return [
                    {
                        styleIDs: [owner, ...(others as string[])],
                        authoredId: value.authoredId,
                        props: Object.entries(value.properties).map(([name, item]) => property(name, item)),
                    },
                ];
            });
        }),
    );
    // Роль цветовой схемы указывает на ось выгрузки; модель редактора хранит её ID вариации. Без поля (прежний сервер)
    // роль остаётся неизвестной, и клиент узнаёт цветовую схему по имени.
    const colorSchemeAxis =
        config.colorSchemeVariationId == null
            ? undefined
            : variations[config.variations.findIndex((axis) => axis.id === config.colorSchemeVariationId)];
    return {
        combinations,
        ...(config.colorSchemeVariationId === undefined ? {} : { colorSchemeVariationID: colorSchemeAxis?.id ?? null }),
        defaultVariations: config.defaults.map((item) => {
            const axis = axisByName.get(item.id);
            const variation = variationByName.get(item.id);
            const variationId = axis?.variationId ?? variation?.id ?? item.id;
            const styleName = String(unwrapValue(item.value) ?? '');
            return {
                variationID: variationId,
                styleID:
                    axis?.values.find((value) => !value.targets?.length && value.name === styleName)?.styleId ??
                    stylesByVariation.get(variationId)?.find((style) => style.name === styleName)?.id ??
                    styleName,
            };
        }),
        invariantProps: Object.entries(config.invariants).map(([name, item]) => property(name, item)),
        variations,
    };
};

const createRequestLimiter = (maximum: number) => {
    let active = 0;
    const waiting: Array<() => void> = [];
    return async <T>(request: () => Promise<T>): Promise<T> => {
        if (active >= maximum) await new Promise<void>((resolve) => waiting.push(resolve));
        active += 1;
        try {
            return await request();
        } finally {
            active -= 1;
            waiting.shift()?.();
        }
    };
};

const COMPONENT_LOAD_CONCURRENCY = 4;

/** Данные, из которых собирается `Meta`: либо списки всей ДС, либо они же, ограниченные одним компонентом. */
interface ComponentSources {
    coreReleaseId?: string;
    coreSelectionRevision?: number;
    links: DesignSystemComponentDto[];
    catalog: ComponentDto[];
    appearances: AppearanceDto[];
    exported: ComponentConfigExportDto[];
    params: PropertyPlatformParamDto[];
    propertyVariations: PropertyVariationDto[];
    dependencies: ComponentDependencyDto[];
    /** Состояния, которые видит компонент; есть только у editor-bundle. */
    states?: ComponentStateDto[];
    details: (component: ComponentDto) => Promise<{
        properties: ComponentPropertyDto[];
        variations: ComponentVariationDto[];
        styles: ComponentStyleDto[];
        params: PropertyPlatformParamDto[];
    }>;
}

/** Прежний путь: списки всей дизайн-системы и по три чтения на компонент. */
const readComponentLists = async (
    context: EditorContextKey,
    signal: AbortSignal | undefined,
    platform: ComponentDto['platform'],
    componentName: string | undefined,
): Promise<ComponentSources> => {
    const root = apiRoot(context.projectId, context.designSystemId);
    const request = readRequest(context, signal);
    // Compose-превью нужны имена Compose-параметров свойств: без них сборка payload отвечает `missing_mapping`.
    // Связи свойств с вариациями нужны инспектору web- и Compose-компонентов.
    const isWeb = platform === 'web';
    const isCompose = platform === 'compose';
    const empty = <T>() => Promise.resolve({ data: [] as T[] });
    const [links, catalog, appearances, exported, params, propertyVariations, dependencies] = await Promise.all([
        readEditor<DesignSystemComponentDto[]>(`${root}/design-system-components`, request),
        readEditor<ComponentDto[]>(
            `${apiRoot(context.projectId, context.designSystemId)}/components`,
            request,
            undefined,
            300_000,
        ),
        readEditor<AppearanceDto[]>(`${root}/appearances`, request),
        readEditor<ComponentConfigExportDto>(`${root}/component-config/export`, request, {
            platform,
            editorIds: true,
            ...(componentName ? { components: [camelToKebab(componentName)] } : {}),
        }).catch((error: unknown) => {
            if (
                isAxiosError(error) &&
                error.response?.status === 409 &&
                error.response.data?.code === 'CORE_COMPATIBILITY_CONFLICT'
            )
                return null;
            throw error;
        }),
        !componentName && (isWeb || isCompose)
            ? readEditor<PropertyPlatformParamDto[]>(
                  `${apiRoot(context.projectId, context.designSystemId)}/property-platform-params`,
                  request,
                  undefined,
                  300_000,
              )
            : empty<PropertyPlatformParamDto>(),
        isWeb || isCompose
            ? readEditor<PropertyVariationDto[]>(`${root}/property-variations`, request, undefined, 300_000)
            : empty<PropertyVariationDto>(),
        readEditor<ComponentDependencyDto[]>(
            `${apiRoot(context.projectId, context.designSystemId)}/component-deps`,
            request,
            undefined,
            300_000,
        ),
    ]);
    const coreSelectionRevision = requireSameCoreSelectionRevision(
        context,
        [links, catalog, appearances, exported, params, propertyVariations, dependencies].filter(
            (response) => response !== null,
        ),
    );
    const coreReleaseId = requireSameComponentCore(
        context,
        [links, catalog, appearances, exported, params, propertyVariations, dependencies]
            .filter((response) => response !== null)
            .map((response) => componentCoreRelease(response, platform)),
    );
    const limitedRequest = createRequestLimiter(COMPONENT_LOAD_CONCURRENCY);
    const diagnosticExports = exported
        ? [exported.data]
        : (
              await Promise.all(
                  catalog.data
                      .filter(
                          (component) =>
                              component.platform === platform &&
                              links.data.some((link) => link.componentId === component.id) &&
                              (!componentName ||
                                  normalizeComponentName(component.name) === normalizeComponentName(componentName)),
                      )
                      .map(async (component) => {
                          const bundle = await limitedRequest(() =>
                              readEditorBundle(context, signal, platform, component.id),
                          );
                          requireSameComponentCore(context, [coreReleaseId, bundle.coreReleaseId]);
                          return bundle;
                      }),
              )
          ).flatMap((bundle) => bundle.exported);

    return {
        coreReleaseId,
        coreSelectionRevision,
        links: links.data,
        catalog: catalog.data,
        appearances: appearances.data,
        exported: diagnosticExports,
        params: params.data,
        propertyVariations: propertyVariations.data,
        dependencies: dependencies.data,
        details: async (component) => {
            const [properties, variations] = await Promise.all([
                limitedRequest(() =>
                    readEditor<(ComponentPropertyDto & { platformParams?: PropertyPlatformParamDto[] })[]>(
                        `${root}/components/${component.id}/properties`,
                        componentName
                            ? {
                                  ...request,
                                  params: {
                                      ...request.params,

                                      include: 'platformParams',
                                  },
                              }
                            : request,
                        undefined,
                        300_000,
                    ),
                ),
                limitedRequest(() =>
                    readEditor<ComponentVariationDto[]>(
                        `${root}/components/${component.id}/variations`,
                        variationReadRequest(context, signal),
                    ),
                ),
            ]);
            requireSameComponentCore(context, [coreReleaseId, componentCoreRelease(properties, platform)]);
            const styles = componentName
                ? (await readEditor<ComponentStyleDto[]>(`${root}/components/${component.id}/styles`, request)).data
                : (
                      await Promise.all(
                          variations.data.map((variation) =>
                              limitedRequest(() =>
                                  readEditor<ComponentStyleDto[]>(`${root}/variations/${variation.id}/styles`, request),
                              ),
                          ),
                      )
                  ).flatMap((response) => response.data);
            const propertyParams = componentName
                ? properties.data.flatMap((property) => property.platformParams ?? [])
                : params.data;
            return { properties: properties.data, variations: variations.data, styles, params: propertyParams };
        },
    };
};

/** Один компонент — одно чтение: те же DTO, что у списков, уже ограниченные компонентом и его связями. */
const readEditorBundle = async (
    context: EditorContextKey,
    signal: AbortSignal | undefined,
    platform: ComponentDto['platform'],
    componentId: string,
): Promise<ComponentSources> => {
    const request = readRequest(context, signal);
    const response = await readEditor<ComponentEditorBundleDto>(
        `${apiRoot(context.projectId, context.designSystemId)}/components/${componentId}/editor-bundle`,
        { ...request, params: { ...request.params, platform } },
    );
    const { data } = response;
    const catalog = [data.component, ...data.dependencyComponents];
    return {
        coreReleaseId: componentCoreRelease(response, platform),
        coreSelectionRevision: componentCoreSelectionRevision(response),
        // Сервер отдаёт только компоненты, привязанные к этой ДС и платформе.
        links: catalog.map((component) => ({
            id: component.id,
            designSystemId: context.designSystemId,
            componentId: component.id,
        })),
        catalog,
        appearances: data.appearances,
        exported: data.export ? [data.export] : [{ components: data.editorConfigurations ?? [] }],
        params: data.platformParams,
        propertyVariations: data.propertyVariations,
        dependencies: data.dependencies,
        states: data.states,
        details: async () => ({
            properties: data.properties,
            variations: data.variations,
            styles: data.styles,
            params: data.platformParams,
        }),
    };
};

export interface ComponentCatalogEntry {
    coreSelectionRevision?: number;
    componentId: string;
    name: string;
    platform: ComponentDto['platform'];
    /** Связь с дизайн-системой; `null` — компонент скрыт. */
    linkId: string | null;
    /** Компоненты дизайн-системы, которые используют этот: пока они в составе, скрывать его нельзя. */
    usedBy: string[];
    /** Идентификаторы компонентов, от которых зависит этот: скрытые возвращаются вместе с ним. */
    dependsOn: string[];
}

export interface ComponentTemplateEntry {
    coreSelectionRevision?: number;
    componentId: string;
    name: string;
    platform: ComponentDto['platform'];
    /** Компоненты, от которых он зависит по шаблону: сервер добавляет их вместе с ним. */
    dependsOn: string[];
}

const readComponentCatalog = async (context: EditorContextKey, signal?: AbortSignal) => {
    // Компоненты и связи между ними — глобальный каталог; оформления и состав — ресурсы дизайн-системы.
    const catalogRoot = `${apiRoot(context.projectId, context.designSystemId)}/catalog`;
    const root = apiRoot(context.projectId, context.designSystemId);
    const request = readRequest(context, signal);
    const [catalog, appearances, links, dependencies] = await Promise.all([
        readEditor<ComponentDto[]>(
            isPublicDsRead(context) ? `${root}/components` : `${catalogRoot}/components`,
            request,
            undefined,
            300_000,
        ),
        readEditor<AppearanceDto[]>(`${root}/appearances`, request),
        readEditor<DesignSystemComponentDto[]>(`${root}/design-system-components`, request),
        readEditor<ComponentDependencyDto[]>(`${root}/component-deps`, request, undefined, 300_000),
    ]);
    const coreSelectionRevision = requireSameCoreSelectionRevision(context, [
        catalog,
        appearances,
        links,
        dependencies,
    ]);
    const configured = new Set(appearances.data.map((appearance) => appearance.componentId));
    return {
        coreSelectionRevision,
        components: catalog.data.filter(
            (component) =>
                configured.has(component.id) && (component.platform === 'web' || component.platform === 'compose'),
        ),
        appearances: appearances.data,
        dependencies: dependencies.data,
        linkByComponent: new Map(
            links.data
                .filter((link) => link.designSystemId === context.designSystemId)
                .map((link) => [link.componentId, link.id]),
        ),
    };
};

/** Копия объекта без полей со значением `null`: так отправляется тело создания. */
const withoutNulls = <T extends Record<string, unknown>>(value: T): Partial<T> =>
    Object.fromEntries(Object.entries(value).filter(([, item]) => item !== null)) as Partial<T>;

/** Предметный клиент с ограниченным набором операций. */
export const componentRepository = {
    /** Краткая навигация без конфигураций и без чтений свойств/осей/стилей: только компоненты, связанные с дизайн-системой. */
    async loadComponentIndex(context: EditorContextKey, signal?: AbortSignal): Promise<Meta[]> {
        if (!isComponentEditorEnabled()) return [];
        const { components, appearances, linkByComponent, coreSelectionRevision } = await retryComponentCoreRead(
            () => readComponentCatalog(context, signal),
            signal,
        );
        return components
            .filter((component) => linkByComponent.has(component.id))
            .map(
                (component) =>
                    ({
                        name: component.name,
                        description: component.description ?? '',
                        platform: component.platform,
                        serverBinding: {
                            ...(coreSelectionRevision == null ? {} : { coreSelectionRevision }),
                            componentId: component.id,
                            appearanceId:
                                appearances.find((appearance) => appearance.componentId === component.id)?.id ?? '',
                            appearanceNames: appearances
                                .filter((appearance) => appearance.componentId === component.id)
                                .map((appearance) => appearance.name ?? 'default'),
                        },
                        sources: { api: [], variations: [], configs: [] },
                    }) as Meta,
            );
    },

    /** Состав дизайн-системы: скрытый компонент сохраняет оформление, но не имеет связи. */
    async loadComponentCatalog(context: EditorContextKey, signal?: AbortSignal): Promise<ComponentCatalogEntry[]> {
        if (!isComponentEditorEnabled()) return [];
        const { components, dependencies, linkByComponent, coreSelectionRevision } = await retryComponentCoreRead(
            () => readComponentCatalog(context, signal),
            signal,
        );
        const names = new Map(components.map((component) => [component.id, component.name]));
        return components.map((component) => ({
            ...(coreSelectionRevision == null ? {} : { coreSelectionRevision }),
            componentId: component.id,
            name: component.name,
            platform: component.platform,
            linkId: linkByComponent.get(component.id) ?? null,
            usedBy: [
                ...new Set(
                    dependencies
                        .filter(({ childId, parentId }) => childId === component.id && linkByComponent.has(parentId))
                        .map(({ parentId }) => names.get(parentId))
                        .filter((name): name is string => Boolean(name)),
                ),
            ].sort(),
            dependsOn: dependencies
                .filter(({ parentId, childId }) => parentId === component.id && names.has(childId))
                .map(({ childId }) => childId),
        }));
    },

    async hideComponent(context: EditorContextKey, linkId: string, coreSelectionRevision?: number): Promise<void> {
        await http.delete(`${apiRoot(context.projectId, context.designSystemId)}/design-system-components/${linkId}`, {
            headers:
                coreSelectionRevision == null ? {} : { 'X-DS-Core-Selection-Revision': String(coreSelectionRevision) },
        });
    },

    /**
     * Возвращает компонент в дизайн-систему. Со `fromTemplate` компонент без конфигурации собирается из шаблона
     * `ds-service` вместе с зависимостями; без флага восстанавливается только связь.
     */
    async restoreComponent(
        context: EditorContextKey,
        componentId: string,
        fromTemplate = false,
        coreSelectionRevision?: number,
    ): Promise<void> {
        await http.post(
            `${apiRoot(context.projectId, context.designSystemId)}/design-system-components`,
            { componentId, ...(fromTemplate ? { fromTemplate } : {}) },
            {
                headers: {
                    'Idempotency-Key': crypto.randomUUID(),
                    ...(coreSelectionRevision == null
                        ? {}
                        : { 'X-DS-Core-Selection-Revision': String(coreSelectionRevision) }),
                },
            },
        );
    },

    /** Шаблоны web-компонентов `ds-service`, которые можно добавить в дизайн-систему. */
    async loadComponentTemplates(context: EditorContextKey, signal?: AbortSignal): Promise<ComponentTemplateEntry[]> {
        if (!isComponentEditorEnabled()) return [];
        if (isPublicDsRead(context)) return [];
        const templates = await readEditor<ComponentTemplateEntry[]>(
            `${apiRoot(context.projectId, context.designSystemId)}/component-templates`,
            readRequest(context, signal),
            undefined,
            300_000,
        );
        const coreSelectionRevision = componentCoreSelectionRevision(templates);
        return templates.data.map((template) => ({
            ...template,
            ...(coreSelectionRevision == null ? {} : { coreSelectionRevision }),
        }));
    },

    async loadComponentData(
        context: EditorContextKey,
        signal?: AbortSignal,
        platform: ComponentDto['platform'] = 'web',
        componentName?: string,
        componentId?: string,
    ): Promise<Meta[]> {
        // Модель web-компонентов нужна не только разделу «Компоненты»: «Цвета» берут из неё связи токенов,
        // пары контраста и канвас. Флаг прячет раздел, а не данные, поэтому здесь не проверяется.
        // Известный компонент читается одним editor-bundle; без него — прежние списки всей дизайн-системы.
        const isWeb = platform === 'web';
        const isCompose = platform === 'compose';
        const { sources, linkedIds, entries, componentDetails } = await retryComponentCoreRead(async () => {
            const sources: ComponentSources =
                componentId && (isWeb || isCompose)
                    ? await readEditorBundle(context, signal, platform, componentId)
                    : await readComponentLists(context, signal, platform, componentName);
            const { links, catalog, appearances, exported } = sources;
            const linkedIds = new Set(
                links.filter((link) => link.designSystemId === context.designSystemId).map((link) => link.componentId),
            );
            const entries = exported.flatMap((response) => response.components);
            const configuredNames = new Set(entries.map((entry) => normalizeComponentName(entry.componentName)));
            const components = catalog.filter(
                (component) =>
                    linkedIds.has(component.id) &&
                    component.platform === platform &&
                    (!componentId || component.id === componentId) &&
                    (!componentName ||
                        normalizeComponentName(component.name) === normalizeComponentName(componentName)) &&
                    (configuredNames.has(normalizeComponentName(component.name)) ||
                        appearances.some((a) => a.componentId === component.id)),
            );
            const componentDetails = await Promise.all(
                components.map(async (component) => ({ component, details: await sources.details(component) })),
            );
            return { sources, linkedIds, entries, componentDetails };
        }, signal);
        const { catalog, appearances, dependencies, propertyVariations } = sources;
        const depsByParent = collectDependencies(
            dependencies,
            new Map(
                catalog
                    .filter((component) => linkedIds.has(component.id) && component.platform === platform)
                    .map((component) => [component.id, component.name]),
            ),
        );
        return componentDetails.map(({ component, details }) => {
            const { properties, variations, styles, params: propertyParams } = details;
            const webParams = webParamsByProperty(propertyParams);
            const composeParams = composeParamsByProperty(propertyParams);
            const deprecations = deprecationsByProperty(propertyParams, platform);
            const propertyByName = new Map(properties.map((property) => [property.name, property]));
            const variationByName = new Map(variations.map((variation) => [variation.name, variation]));
            const stylesByVariation = new Map<string, ComponentStyleDto[]>();
            styles.forEach((style) =>
                stylesByVariation.set(style.variationId, [...(stylesByVariation.get(style.variationId) ?? []), style]),
            );
            const componentAppearances = appearances.filter(
                (appearance) =>
                    appearance.designSystemId === context.designSystemId && appearance.componentId === component.id,
            );
            const componentEntries = entries.filter(
                (entry) => normalizeComponentName(entry.componentName) === normalizeComponentName(component.name),
            );
            const isDefaultEntry = (entry: { styleName: string }) =>
                componentAppearances.some(
                    (candidate) => candidate.isDefault === true && (candidate.name ?? 'default') === entry.styleName,
                );
            const primaryAppearance =
                componentAppearances.find((candidate) => candidate.isDefault === true) ??
                componentAppearances.find(
                    (candidate) => (candidate.name ?? 'default') === componentEntries[0]?.styleName,
                );
            return {
                name: component.name,
                description: component.description ?? '',
                platform: component.platform,
                deps: depsByParent.get(component.name) ?? [],
                composeParents: [...depsByParent]
                    .filter(([, deps]) =>
                        deps.some((dep) => dep.type === 'compose' && dep.childName === component.name),
                    )
                    .map(([parent]) => parent),
                serverBinding: {
                    coreReleaseId: sources.coreReleaseId,
                    coreSelectionRevision: sources.coreSelectionRevision,
                    componentId: component.id,
                    appearanceId: primaryAppearance?.id ?? componentAppearances[0]?.id ?? '',
                },
                sources: {
                    api: enrichApi(
                        properties.map((property) => ({
                            id: property.id,
                            name: property.name,
                            type: property.type as Meta['sources']['api'][number]['type'],
                            description: property.description ?? undefined,
                            deprecated: deprecations.get(property.id),
                            variations: null,
                            platformMappings: {
                                xml: null,
                                compose: composeParams.get(property.id)?.join(',') ?? null,
                                ios: null,
                                web: null,
                            },
                            stateSupport: stateSupportOf(property, sources.states),
                            ...(property.type === 'enum'
                                ? {
                                      values: property.values ?? [],
                                      defaultValue: property.defaultValue ?? undefined,
                                  }
                                : {}),
                        })),
                        webParams,
                        variationNamesByProperty(
                            propertyVariations,
                            new Map(variations.map((variation) => [variation.id, variation.name])),
                        ),
                    ),
                    variations,
                    // Конфигурация по умолчанию — первой: редактор открывает её, пока не выбрана другая.
                    configs: [...componentEntries]
                        .sort((a, b) => Number(isDefaultEntry(b)) - Number(isDefaultEntry(a)))
                        .map((entry) => {
                            const appearance = componentAppearances.find(
                                (candidate) => (candidate.name ?? 'default') === entry.styleName,
                            );
                            return {
                                id: appearance?.id ?? `${component.id}:${component.platform}:${entry.styleName}`,
                                name: entry.styleName,
                                isDefault: appearance?.isDefault === true,
                                config: toLegacyComponentConfig(
                                    entry.config,
                                    propertyByName,
                                    variationByName,
                                    stylesByVariation,
                                ),
                            };
                        }),
                },
            } as Meta;
        });
    },

    async loadComposeComponentData(context: EditorContextKey, signal?: AbortSignal): Promise<Meta[]> {
        if (!isComponentEditorEnabled()) return [];
        try {
            return markComposeComponents(
                (await this.loadComponentData(context, signal, 'compose')).filter(hasConfiguration),
            );
        } catch (error) {
            if (signal?.aborted) throw error;
            console.error('[ComponentRepository] Не удалось загрузить Compose-компоненты', error);
            return [];
        }
    },

    async saveComponentMutation(
        context: EditorContextKey,
        meta: Meta,
        mutation: PendingComponentMutation,
        baseRevisions: Record<string, number>,
        onPendingUpdate?: (revisions: Record<string, number>) => void,
        resolveReference?: (value: string) => StyleReferenceInput | undefined,
        signal = authService.getSessionSignal(),
    ): Promise<Record<string, number>> {
        authService.assertSession(signal);
        const sessionRequest = (headers: AxiosRequestConfig['headers']) => {
            authService.assertSession(signal);
            return { headers, signal };
        };
        // Правка пишется в конфигурацию, открытую в редакторе; старые операции без неё — в основную.
        const binding = meta.serverBinding && {
            ...meta.serverBinding,
            appearanceId: mutation.appearanceId ?? meta.serverBinding.appearanceId,
        };
        if ([binding?.componentId, binding?.appearanceId].some((value) => !value))
            throw new Error('COMPONENT_SERVER_BINDING_REQUIRED');
        const stableBinding = binding as { componentId: string; appearanceId: string };
        const root = apiRoot(context.projectId, context.designSystemId);
        const request = { params: context.versionId ? { versionId: context.versionId } : undefined, signal };
        const [axes, axisValues, invariantValues, variationValues, states, stateSets, tokens] = await Promise.all([
            readEditor<AppearanceVariationDto[]>(`${root}/appearance-variations`, request),
            readEditor<AppearanceVariationValueDto[]>(`${root}/appearance-variation-values`, request),
            readEditor<PropertyValueDto[]>(
                `${root}/invariant-property-values/by-component/${stableBinding.componentId}`,
                request,
            ),
            readEditor<PropertyValueDto[]>(
                `${root}/variation-property-values/by-appearance/${stableBinding.appearanceId}`,
                request,
            ),
            readEditor<ComponentStateDto[]>(`${apiRoot(context.projectId, context.designSystemId)}/states`, request),
            readEditor<ComponentStateSetDto[]>(`${apiRoot(context.projectId)}/state-sets`, request),
            readEditor<TokenDefinitionDto[]>(`${root}/tokens`, request),
        ]);
        authService.assertSession(signal);
        const revisions = { ...baseRevisions };
        const axisByVariation = new Map(
            axes.data
                .filter((axis) => axis.appearanceId === stableBinding.appearanceId)
                .map((axis) => [axis.variationId, axis]),
        );
        const axisValueByStyle = new Map(axisValues.data.map((value) => [value.styleId, value]));
        const stateNameById = new Map(states.data.map((state) => [state.id, state.name]));
        const stateNamesBySet = new Map(
            stateSets.data.map((set) => [
                set.id,
                set.stateIds
                    .map((id) => stateNameById.get(id))
                    .filter(Boolean)
                    .sort()
                    .join('+'),
            ]),
        );
        const tokenIdByName = new Map(tokens.data.map((token) => [token.name, token.id]));
        // Инварианты читаются по компоненту для всех его конфигураций: правка открытой не должна найти чужое значение.
        const propertyValues = [
            ...invariantValues.data.filter((value) => value.appearanceId === stableBinding.appearanceId),
            ...variationValues.data,
        ];
        const propertyKey = (change: Extract<ComponentChange, { kind: 'property' }>) =>
            [change.styleId ?? 'invariant', change.propertyId, [...change.stateNames].sort().join('+')].join(':');
        const valueByKey = new Map(
            propertyValues.map((value) => [
                [value.styleId ?? 'invariant', value.propertyId, stateNamesBySet.get(value.stateSetId) ?? ''].join(':'),
                value,
            ]),
        );
        const coreSelectionRevision = mutation.coreSelectionRevision ?? binding?.coreSelectionRevision;
        const coreHeaders =
            coreSelectionRevision === undefined
                ? {}
                : {
                      'X-DS-Core-Selection-Revision': String(coreSelectionRevision),
                  };
        const entityHeaders = (entityType: string, entityId: string, idempotencyKey?: string) => ({
            ...coreHeaders,
            'X-DS-Base-Revision': String(revisions[`${entityType}:${entityId}`] ?? 0),
            ...(idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : {}),
        });
        const acceptMetadata = (headers: unknown) => {
            authService.assertSession(signal);
            invalidateEditorReads(context);
            const raw = (headers as Record<string, unknown> | undefined)?.['x-ds-mutation-metadata'];
            parseMutationMetadata(raw).forEach((item) => {
                revisions[`${item.entityType}:${item.entityId}`] = item.revision;
            });
            onPendingUpdate?.({ ...revisions });
        };
        const idempotency = (key: string) =>
            mutation.idempotencyKeys[key] ??
            (() => {
                const value = crypto.randomUUID();
                mutation.idempotencyKeys[key] = value;
                onPendingUpdate?.({ ...revisions });
                return value;
            })();
        const aliases = (mutation.styleAliases ??= {});
        Object.entries(mutation.requestBodies ?? {}).forEach(([key, body]) => {
            if (key.startsWith('axis-value:')) aliases[key.slice('axis-value:'.length)] ??= body.styleId;
        });
        const createdStyleIds = new Map<string, string>();
        const actualStyleId = (id: string) => createdStyleIds.get(id) ?? aliases[id] ?? id;
        const normalizeStyleIds = (config: PendingComponentMutation['before']) => ({
            ...config,
            defaultVariations: config.defaultVariations.map((item) => ({
                ...item,
                styleID: actualStyleId(item.styleID),
            })),
            variations: config.variations.map((variation) => ({
                ...variation,
                styles: variation.styles?.map((style) => ({ ...style, id: actualStyleId(style.id) })),
            })),
        });
        // Идентичность сравнивается по серверному ID, но ключи подготовленного создания остаются локальными.
        const originalStyleIds = new Map(
            mutation.after.variations.flatMap(
                (variation) => variation.styles?.map((style) => [actualStyleId(style.id), style.id] as const) ?? [],
            ),
        );
        const changes = componentChanges(normalizeStyleIds(mutation.before), normalizeStyleIds(mutation.after));

        await applySequentially(
            changes.filter(
                (item): item is Extract<ComponentChange, { kind: 'property' }> & { action: 'delete' } =>
                    item.kind === 'property' && item.action === 'delete',
            ),
            async (change) => {
                const existing = valueByKey.get(
                    propertyKey({
                        ...change,
                        styleId: change.styleId ? actualStyleId(change.styleId) : undefined,
                    }),
                );
                if (!existing) return;
                const entityType = change.styleId ? 'variation-property-value' : 'invariant-property-value';
                const response = await http.delete(
                    `${root}/${change.styleId ? 'variation' : 'invariant'}-property-values/${existing.id}`,
                    sessionRequest(entityHeaders(entityType, existing.id)),
                );
                acceptMetadata(response.headers);
            },
        );

        await applySequentially(
            changes.filter(
                (item): item is Extract<ComponentChange, { kind: 'style' }> & { action: 'create' } =>
                    item.kind === 'style' && item.action === 'create',
            ),
            async (change) => {
                const originalStyleId = originalStyleIds.get(change.styleId) ?? change.styleId;
                const created = await http.post<ComponentStyleDto>(
                    `${root}/styles`,
                    {
                        variationId: change.variationId,
                        name: change.name,
                    },
                    sessionRequest(entityHeaders('style', originalStyleId, idempotency(`style:${originalStyleId}`))),
                );
                aliases[originalStyleId] = created.data.id;
                createdStyleIds.set(change.styleId, created.data.id);
                acceptMetadata(created.headers);
                const axis = axisByVariation.get(change.variationId);
                if (!axis) throw new Error('APPEARANCE_VARIATION_NOT_FOUND');
                const operationKey = `axis-value:${originalStyleId}`;
                const bodies = (mutation.requestBodies ??= {});
                if (!bodies[operationKey]) {
                    bodies[operationKey] = {
                        appearanceVariationId: axis.id,
                        styleId: created.data.id,
                        position: axisValues.data.filter((value) => value.appearanceVariationId === axis.id).length,
                    };
                    onPendingUpdate?.({ ...revisions });
                }
                const linked = await http.post<AppearanceVariationValueDto>(
                    `${root}/appearance-variation-values`,
                    bodies[operationKey],
                    sessionRequest(
                        entityHeaders('appearance-variation-value', change.styleId, idempotency(operationKey)),
                    ),
                );
                acceptMetadata(linked.headers);
                axisValueByStyle.set(created.data.id, linked.data);
                if (!axisValues.data.some(({ id }) => id === linked.data.id)) axisValues.data.push(linked.data);
            },
        );

        await applySequentially(
            changes.filter((item): item is Extract<ComponentChange, { kind: 'default' }> => item.kind === 'default'),
            async (change) => {
                const axis = axisByVariation.get(change.variationId);
                if (!axis) throw new Error('APPEARANCE_VARIATION_NOT_FOUND');
                const response = await http.patch(
                    `${root}/appearance-variations/${axis.id}`,
                    { defaultStyleId: change.styleId ? actualStyleId(change.styleId) : null },
                    sessionRequest(entityHeaders('appearance-variation', axis.id)),
                );
                acceptMetadata(response.headers);
            },
        );

        // Набор ищется по идентификаторам, а имена разрешаются в пределах компонента (сначала общее состояние, затем
        // собственное), как у ds-service: одноимённое состояние другого компонента в набор не попадает.
        const setIdByStates = new Map(stateSets.data.map((set) => [[...set.stateIds].sort().join(','), set.id]));
        const resolveStateSet = async (stateNames: string[]) => {
            const stateIds = stateNames.map((name) => resolveStateId(name, stableBinding.componentId, states.data));
            if (stateIds.some((id) => !id)) throw new Error('COMPONENT_STATE_NOT_FOUND');
            const key = [...new Set(stateIds as string[])].sort().join(',');
            const existing = setIdByStates.get(key);
            if (existing) return existing;
            return (
                await http.post<{ id: string }>(
                    `${apiRoot(context.projectId)}/state-sets/resolve`,
                    { stateIds },
                    sessionRequest({ ...coreHeaders, 'Idempotency-Key': idempotency(`state-set:${key}`) }),
                )
            ).data.id;
        };
        let deferredRejection: unknown;
        await applySequentially(
            changes.filter(
                (item): item is Extract<ComponentChange, { kind: 'property' }> & { action: 'upsert' } =>
                    item.kind === 'property' && item.action === 'upsert',
            ),
            async (change) => {
                try {
                    const resolvedStyleId = change.styleId ? actualStyleId(change.styleId) : undefined;
                    const actual = { ...change, styleId: resolvedStyleId };
                    const existing = valueByKey.get(propertyKey(actual));
                    // Ссылка на стиль вложенного компонента пишется операцией оформления с `reference`, а не значением.
                    if (
                        resolveReference &&
                        change.value != null &&
                        meta.sources.api.find((property) => property.id === change.propertyId)?.type ===
                            'component_style'
                    ) {
                        const reference = resolveReference(String(change.value));
                        if (!reference) throw new Error('COMPONENT_STYLE_REFERENCE_NOT_RESOLVED');
                        const operationKey = `property:${propertyKey(actual)}`;
                        try {
                            const response = await http.put(
                                `${root}/appearances/${stableBinding.appearanceId}/property-values`,
                                {
                                    propertyId: change.propertyId,
                                    styleIds: resolvedStyleId ? [resolvedStyleId] : [],
                                    states: change.stateNames,
                                    reference,
                                },
                                sessionRequest({ ...coreHeaders, 'Idempotency-Key': idempotency(operationKey) }),
                            );
                            acceptMetadata(response.headers);
                        } catch (error) {
                            // ds-service кладёт код отказа в поле `error`, `code` — прежняя форма ответа. Проверяются
                            // оба: общий `error` не должен перекрыть конкретный `code`.
                            const data = isAxiosError(error) ? error.response?.data : undefined;
                            const message =
                                styleReferenceErrorMessage(data?.error) ?? styleReferenceErrorMessage(data?.code);
                            throw message ? new AutosaveRejection(message, error) : error;
                        }
                        return;
                    }
                    // Значение `enum` — литерал из списка ядра как есть: скобки не срезаются, токен по имени не ищется.
                    const isEnum =
                        meta.sources.api.find((property) => property.id === change.propertyId)?.type === 'enum';
                    const rawValue =
                        change.value == null
                            ? null
                            : isEnum
                              ? String(change.value)
                              : String(change.value).replace(/^\[|\]$/g, '');
                    const tokenName = rawValue?.replace(/^(light|dark)\./, '') ?? '';
                    const tokenId = isEnum ? null : (tokenIdByName.get(tokenName) ?? null);
                    // В PATCH `null` — очистка поля: при смене токена на сырое значение (и обратно) прежнее поле должно
                    // быть сброшено явно, поэтому тело правки отправляется целиком. У `enum` сбрасываются и поправка,
                    // и прозрачность, сохранённые до смены типа свойства.
                    const body = {
                        tokenId,
                        value: tokenId ? null : rawValue,
                        adjustment: isEnum || change.adjustment == null ? null : String(change.adjustment),
                        ...(isEnum ? { alpha: null } : {}),
                    };
                    const entityType = resolvedStyleId ? 'variation-property-value' : 'invariant-property-value';
                    if (existing) {
                        const response = await http.patch(
                            `${root}/${resolvedStyleId ? 'variation' : 'invariant'}-property-values/${existing.id}`,
                            body,
                            sessionRequest(entityHeaders(entityType, existing.id)),
                        );
                        acceptMetadata(response.headers);
                        return;
                    }
                    const stateSetId = await resolveStateSet(change.stateNames);
                    // Создание: сервер отклоняет явный `null` (`400 invalid_body`), поэтому пустые поля не отправляются.
                    const createBody = withoutNulls(
                        resolvedStyleId
                            ? {
                                  ...body,
                                  propertyId: change.propertyId,
                                  styleId: resolvedStyleId,
                                  appearanceId: stableBinding.appearanceId,
                                  stateSetId,
                              }
                            : {
                                  ...body,
                                  propertyId: change.propertyId,
                                  componentId: stableBinding.componentId,
                                  appearanceId: stableBinding.appearanceId,
                                  stateSetId,
                              },
                    );
                    const operationKey = `property:${propertyKey(actual)}`;
                    const response = await http.post<PropertyValueDto>(
                        `${root}/${resolvedStyleId ? 'variation' : 'invariant'}-property-values`,
                        createBody,
                        sessionRequest(entityHeaders(entityType, operationKey, idempotency(operationKey))),
                    );
                    acceptMetadata(response.headers);
                } catch (error) {
                    // Иконки нет в каталоге или признак свойства не допускает набор состояний: остальные правки окна
                    // всё равно записываются, а отказ поднимается после них, чтобы редактор вернул прежнее значение.
                    const rejection = stateRejection(error);
                    if (!isUnknownIconError(error) && !isStateRejection(rejection)) throw error;
                    deferredRejection ??= rejection;
                }
            },
        );

        await applySequentially(
            changes.filter(
                (item): item is Extract<ComponentChange, { kind: 'style' }> & { action: 'delete' } =>
                    item.kind === 'style' && item.action === 'delete',
            ),
            async (change) => {
                const serverStyleId = actualStyleId(change.styleId);
                const axisValue = axisValueByStyle.get(serverStyleId);
                if (axisValue) {
                    const unlinked = await http.delete(
                        `${root}/appearance-variation-values/${axisValue.id}`,
                        sessionRequest(entityHeaders('appearance-variation-value', axisValue.id)),
                    );
                    acceptMetadata(unlinked.headers);
                }
                const deleted = await http.delete(
                    `${root}/styles/${serverStyleId}`,
                    sessionRequest(entityHeaders('style', serverStyleId)),
                );
                acceptMetadata(deleted.headers);
            },
        );
        if (deferredRejection) throw deferredRejection;
        return revisions;
    },
};
