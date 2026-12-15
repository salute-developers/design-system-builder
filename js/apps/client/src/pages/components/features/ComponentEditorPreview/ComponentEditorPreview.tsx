import { usePreviewLocationStatus } from '../../../../composePreview/ComposePreviewHost';
import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';

import { Config, DesignSystem, Theme } from '../../../../controllers';
import { isDebugMode } from '../../../../utils/debugMode';
import { SegmentButtonItem, SelectButtonItem } from '../../../../components';
import {
    COMPOSE_HOST_DEFAULTS,
    ComposePreviewSlot,
    useComposePreviewHost,
    useWebPreviewPluginAt,
    DEFAULT_WEB_STORY_ID,
    assembleComposePreviewPayload,
    assembleWebPreviewPayload,
    createComponentPreviewDraft,
    hasConfiguration,
    isComposePreviewEnvironmentSupported,
    loadComposePreviewManifest,
    PreviewComponentDescription,
    PreviewExamplePropertyDescription,
    PreviewPayloadInput,
    StyleReferenceResolver,
    viewTokenId,
    PREVIEW_VIEWS,
    type PreviewView,
} from '../../../../composePreview';

import { ComposePayloadDebug } from './ComposePayloadDebug';
import { PreviewEnvironmentBar, type PreviewPlatform, type PreviewPlatformOption } from './PreviewEnvironmentBar';
import {
    Root,
    StyledPreviewShadow,
    StyledComponentWrapper,
    StyledPreviewUnavailable,
} from './ComponentEditorPreview.styles';
import { restorePaletteColor } from '../../../../palette/activePalette';
import { iconPreviewAsset, useIconCatalog } from '../../../../modules/icons';
import type { StoryArgs, StoryArgValue, StoryChoice } from './storyArgs';

interface ComponentEditorPreviewProps {
    config: Config;
    theme: Theme;
    args: Record<string, string | boolean>;
    themeModeList: SegmentButtonItem[];
    themeMode: SegmentButtonItem;
    onUpdateThemeMode: (value: SegmentButtonItem) => void;
    /** Заголовок сочетания в панели окружения: «Chip M Default». */
    title: string;
    /** Платформы компонента для меню панели окружения. */
    platforms: PreviewPlatformOption[];
    onPlatformSelect: (platform: PreviewPlatform) => void;
    /** Разворачивает ссылки на стили других Compose-компонентов; без него вложенные стили не передаются. */
    resolveStyleReference?: StyleReferenceResolver;
    /** Дизайн-система компонента: из неё в payload web-плагина попадают стили связанных компонентов. */
    designSystem?: DesignSystem;
    /** Экземпляры `Config` связанных компонентов между пересборками payload. */
    relatedConfigs?: Map<string, Config>;
    /** Аргументы story активного рендерера для инспектора; `undefined`, пока плагин их не описал. */
    onStoryArgsChange?: (storyArgs: StoryArgs | undefined) => void;
    /** Догрузка компонента ДС по маршруту: связанные компоненты из описания web-плагина (`relatedComponents`). */
    onLoadComponent?: (route: string) => Promise<void>;
}

/** Связанные компоненты из описания web-плагина относительно данных ДС. */
interface DescribedRelatedStatus {
    /** Нет в индексе компонентов ДС. */
    missing: string[];
    /** Есть в индексе, но без конфигураций: данные компонента ещё не прочитаны. */
    unloaded: string[];
}

/** Чтение связанного компонента: идёт, завершилось или не удалось. */
type RelatedLoadState = 'loading' | 'loaded' | 'failed';

/** Чтения связанных компонентов, запущенные для компонента редактора `owner`: имя → состояние чтения. */
interface RelatedLoads {
    owner: string;
    states: Record<string, RelatedLoadState>;
}

/** Причина, по которой web-превью не строится из-за связанных компонентов. */
const relatedUnavailableReason = (missing: string[], failed: string[]) =>
    [
        missing.length ? `для превью нужны компоненты, которых нет в дизайн-системе: ${missing.join(', ')}` : '',
        failed.length ? `не удалось прочитать компоненты, нужные превью: ${failed.join(', ')}` : '',
    ]
        .filter(Boolean)
        .join('; ');

type ExampleValues = Record<string, string | number | boolean>;

const COMPOSE_RENDERER = { label: 'Compose', value: 'compose' };
/** Web-плагин превью: web-компонент рисует только плагин в iframe. */
const WEB_PLUGIN_RENDERER = { label: 'Плагин', value: 'web-plugin' };

export const ComponentEditorPreview = (props: ComponentEditorPreviewProps) => {
    const {
        config,
        theme,
        args,
        themeMode,
        themeModeList,
        onUpdateThemeMode,
        title,
        platforms,
        onPlatformSelect,
        resolveStyleReference,
        designSystem,
        relatedConfigs,
        onStoryArgsChange,
        onLoadComponent,
    } = props;

    const variations = config.getVariations();
    const componentName = config.getName();

    const variationNames = new Set(variations.map((variation) => variation.getName()));

    const styleNameByID = new Map(
        variations.flatMap(
            (variation) => variation.getStyles()?.map((style) => [style.getID(), style.getName()]) ?? [],
        ),
    );

    const isResolved = Object.entries(args).every(([name, value]) => {
        if (!variationNames.has(name)) {
            return true;
        }

        return typeof value === 'string' && styleNameByID.has(value);
    });

    // Вид контейнера, как `ViewContainer` plasma: в `onDark`/`onLight` цвета темы берутся из `on-dark`/`on-light`.
    const [view, setView] = useState<PreviewView>('default');
    // Фон области — `background.default.primary` выбранного режима с учётом вида: Compose получает его цвет,
    // web-плагин — сам токен в `theme`, где значение уже подменено видом.
    const surfaceToken = `${themeMode.value}.background.default.primary`;
    const surfaceColor = restorePaletteColor(
        theme.getTokenValue(viewTokenId(surfaceToken, view), 'color', 'web') || '#FFFFFFFF',
        -1,
        surfaceToken,
    );
    // Web-компонент рисует web-плагин; Compose — для web-компонента с Compose-метаданными, если пользователь выберет.
    const [rendererMode, setRendererMode] = useState<SelectButtonItem>(() =>
        config.getPlatform() === 'compose' ? COMPOSE_RENDERER : WEB_PLUGIN_RENDERER,
    );
    const [loadedComposeMetadata, setComposePreviewMetadata] = useState<{
        componentId: string;
        storyId: string;
        /** Компонент редактора, для которого метаданные загружены: после переключения они устаревают. */
        owner: string;
    }>();
    // Манифест загружен, а компонента в нём нет: плагин такой компонент не нарисует.
    const [missingFromPlugin, setMissingFromPlugin] = useState(false);
    const [composeDescription, setComposeDescription] = useState<PreviewComponentDescription>();
    const [composeDescriptionError, setComposeDescriptionError] = useState<string>();
    const [composeExampleProps, setComposeExampleProps] = useState<ExampleValues>({});
    const [webDescription, setWebDescription] = useState<PreviewComponentDescription>();
    const [webDescriptionError, setWebDescriptionError] = useState<{ owner: string; message: string }>();
    const componentNameRef = useRef(componentName);
    componentNameRef.current = componentName;
    const [webExampleProps, setWebExampleProps] = useState<ExampleValues>({});
    // Story web-плагина, выбранная пользователем; принадлежит компоненту `owner`. Без выбора плагин описывает story
    // по умолчанию.
    const [selectedWebStory, setSelectedWebStory] = useState<{ owner: string; id: string }>();
    // Истории web-плагина хранятся отдельно от описания: список нужен и пока плагин описывает выбранную историю, и
    // после ошибки её описания, чтобы вернуться к другой.
    const [webStories, setWebStories] = useState<{ owner: string; items: StoryChoice['items'] }>();
    const composePreviewMetadata = loadedComposeMetadata?.owner === componentName ? loadedComposeMetadata : undefined;
    const webStoryId = selectedWebStory?.owner === componentName ? selectedWebStory.id : undefined;
    // Описание действует, только если оно про текущий компонент и выбранную историю: пока плагин описывает новую
    // историю, поля и значения прежней не показываются и в payload не попадают.
    const currentWebDescription =
        webDescription?.componentId === componentName && (!webStoryId || webDescription.storyId === webStoryId)
            ? webDescription
            : undefined;
    const coreCompose = useComposePreviewHost('compose');
    const composePluginUrl = coreCompose?.pluginUrl;
    const composeLocationStatus = usePreviewLocationStatus('compose');
    const webLocationStatus = usePreviewLocationStatus('web');
    const composeEnvironmentSupported = useMemo(() => isComposePreviewEnvironmentSupported(), []);
    // Compose-компонент существует только в Compose-плагине.
    const isComposeComponent = config.getPlatform() === 'compose';
    const supportsCompose = Boolean(composePreviewMetadata);
    const hasComposeMetadata = Boolean(config.getPreviewMetadata().componentId);
    const isWebComponent = config.getPlatform() === 'web';
    // Web-компонент рисует только web-плагин: адрес известен (из сборки или от бэкенда), манифест совместим и
    // перечисляет компонент.
    const coreWeb = useComposePreviewHost('web');
    const webPlugin = useWebPreviewPluginAt(isWebComponent ? componentName : undefined, coreWeb?.pluginUrl);
    // Связанные компоненты story называет описание web-плагина: связи ДС после выбора Core их не гарантируют.
    // Payload ждёт описание и чтение этих компонентов, иначе story получила бы компонент без стилей.
    // Последний полученный список связанных компонентов этого компонента: ошибка описания другой story его не стирает.
    const [knownRelated, setKnownRelated] = useState<{ owner: string; names: string[] }>();
    const describedRelated =
        webDescription?.componentId === componentName
            ? webDescription.relatedComponents
            : knownRelated?.owner === componentName
              ? knownRelated.names
              : undefined;
    const describedRelatedStatus = useMemo<DescribedRelatedStatus>(() => {
        const status: DescribedRelatedStatus = { missing: [], unloaded: [] };
        if (!describedRelated?.length || !designSystem) return status;
        const components = designSystem.getComponentsData();
        for (const name of new Set(describedRelated)) {
            if (name === componentName) continue;
            const meta = components.find((item) => item.name === name);
            if (!meta) status.missing.push(name);
            else if (!hasConfiguration(meta)) status.unloaded.push(name);
        }
        return status;
    }, [describedRelated, designSystem, componentName]);
    const [relatedLoads, setRelatedLoads] = useState<RelatedLoads>();
    const relatedStates = relatedLoads?.owner === componentName ? relatedLoads.states : {};
    useEffect(() => {
        if (!onLoadComponent) return;
        const names = describedRelatedStatus.unloaded.filter((name) => !(name in relatedStates));
        if (!names.length) return;
        const owner = componentName;
        // Состояние относится к компоненту `owner`: чтение, завершившееся после переключения, его не меняет.
        const update = (name: string, state: RelatedLoadState) =>
            setRelatedLoads((current) => {
                const base = current?.owner === owner ? current.states : undefined;
                if (state !== 'loading' && !base) return current;
                return { owner, states: { ...base, [name]: state } };
            });
        // Каждое имя читается один раз на открытие компонента: без конфигураций и после чтения компонент считается
        // отсутствующим, а неудавшееся чтение повторяется при следующем открытии компонента.
        for (const name of names) {
            update(name, 'loading');
            onLoadComponent(name).then(
                () => update(name, 'loaded'),
                () => update(name, 'failed'),
            );
        }
    }, [onLoadComponent, describedRelatedStatus, relatedStates, componentName]);
    const relatedPending =
        Boolean(onLoadComponent) &&
        describedRelatedStatus.unloaded.some((name) => !relatedStates[name] || relatedStates[name] === 'loading');
    const relatedMissing = [
        ...describedRelatedStatus.missing,
        ...describedRelatedStatus.unloaded.filter((name) => !onLoadComponent || relatedStates[name] === 'loaded'),
    ];
    const relatedFailed = onLoadComponent
        ? describedRelatedStatus.unloaded.filter((name) => relatedStates[name] === 'failed')
        : [];
    // Ошибка описания относится к своему компоненту: после переключения она не разрешает payload нового без описания.
    const currentDescriptionError =
        webDescriptionError?.owner === componentName ? webDescriptionError.message : undefined;
    // Описание ещё не пришло: область плагина уже открыта и запрашивает его без payload.
    const awaitingWebDescription = webDescription?.componentId !== componentName && !currentDescriptionError;
    const webWaiting = awaitingWebDescription || relatedPending;
    const relatedReason = relatedUnavailableReason(relatedMissing, relatedFailed);
    // Иконки рисуются из SVG каталога билдера: плагин получает их ресурсами payload и не держит свой набор.
    const iconCatalog = useIconCatalog(designSystem?.getParameters()?.projectId).data;
    const resolveIconAsset = useCallback(
        (value: string) => {
            const asset = iconPreviewAsset(iconCatalog, value);
            return asset && { ...asset, url: new URL(asset.url, window.location.href).href };
        },
        [iconCatalog],
    );
    const debugMode = isDebugMode();
    const rendererModes = useMemo(
        () => (supportsCompose ? [WEB_PLUGIN_RENDERER, COMPOSE_RENDERER] : [WEB_PLUGIN_RENDERER]),
        [supportsCompose],
    );
    // Режим «залипает» в состоянии, когда пользователь переходит к компоненту без него: тогда эффективным
    // остаётся web-плагин.
    const activeRendererItem = isComposeComponent
        ? rendererMode
        : (rendererModes.find((item) => item.value === rendererMode.value) ?? rendererModes[0]);
    const activeRenderer = activeRendererItem.value;
    const locationStatus = activeRenderer === 'compose' ? composeLocationStatus : webLocationStatus;
    const composeAssembly = useMemo(() => {
        // После переключения компонента `args` ещё держат стили предыдущего: payload с ними не собираем,
        // последний актуальный остаётся в превью, пока редактор не принесёт выборы нового компонента.
        if (!isResolved) return { ok: false as const, diagnostics: [] };
        // Примеры и описание принадлежат компоненту, который описал плагин; чужие после переключения не используются.
        // Значения по умолчанию в payload не нужны: плагин сам оставляет default state для отсутствующих ключей.
        const descriptionMatches =
            composeDescription !== undefined &&
            composeDescription.componentId === (composePreviewMetadata ?? config.getPreviewMetadata()).componentId;
        const payloadExampleProps = descriptionMatches
            ? Object.fromEntries(
                  Object.entries(composeExampleProps).filter(
                      ([name, value]) =>
                          composeDescription.properties.find((property) => property.name === name)?.defaultValue !==
                          value,
                  ),
              )
            : {};
        const draft = createComponentPreviewDraft({
            config,
            theme,
            previewMetadata: composePreviewMetadata,
            args,
            variationSelections: args,
            resolveStyleReference,
            hostDefaults: COMPOSE_HOST_DEFAULTS,
            exampleProps: payloadExampleProps,
            themeMode: String(themeMode.value),
            themeValuePlatform: 'android',
            view,
            surface: { width: 360, height: 160, background: surfaceColor },
            resolveIconAsset,
        });
        return draft.ok ? assembleComposePreviewPayload(draft.draft) : draft;
    }, [
        args,
        isResolved,
        surfaceColor,
        composePreviewMetadata,
        composeDescription,
        composeExampleProps,
        config,
        config.getRevision(),
        resolveStyleReference,
        resolveIconAsset,
        theme,
        theme.getRevision(),
        themeMode,
        view,
    ]);
    // Объект payload меняется только вместе с содержимым: иначе каждое промежуточное состояние редактора
    // (сброс примеров, загрузка метаданных, ответ describe) уходило бы в плагин как отдельный payload.
    const payloadCache = useRef<{ key: string; payload: PreviewPayloadInput }>();
    const composePayload = useMemo(() => {
        if (!composeAssembly.ok || !('payload' in composeAssembly)) return undefined;
        const key = JSON.stringify(composeAssembly.payload);
        if (payloadCache.current?.key === key) return payloadCache.current.payload;
        payloadCache.current = { key, payload: composeAssembly.payload };
        return composeAssembly.payload;
    }, [composeAssembly]);
    // Кадр принадлежит компоненту редактора: после переключения payload прежнего компонента в превью не уходит,
    // область показывает загрузку, пока не соберётся payload нового.
    const composeOwner = `${config.getPlatform()}:${componentName}`;
    const lastComposePayload = useRef<{ owner: string; payload: PreviewPayloadInput }>();
    if (composePayload) lastComposePayload.current = { owner: composeOwner, payload: composePayload };
    const currentComposePayload =
        lastComposePayload.current?.owner === composeOwner ? lastComposePayload.current.payload : undefined;
    const composeDiagnostic = missingFromPlugin
        ? `Компонент ${componentName} не зарегистрирован в Compose-плагине`
        : (composeDescriptionError ?? (composeAssembly.ok ? undefined : composeAssembly.diagnostics[0]?.message));

    // Описание story и выбор рендерера принадлежат компоненту, а не конфигурации: при переключении конфигурации или
    // перечитывании компонента экземпляр `config` новый, но плагин заново его не описывает, поэтому сброс — только при
    // смене компонента. Метаданные превью тоже общие для конфигураций и читаются из последнего экземпляра.
    const latestConfig = useRef(config);
    latestConfig.current = config;
    useEffect(() => {
        let cancelled = false;
        setComposePreviewMetadata(undefined);
        setMissingFromPlugin(false);
        setComposeDescription(undefined);
        setComposeExampleProps({});
        setComposeDescriptionError(undefined);
        setWebDescription(undefined);
        setWebExampleProps({});
        setWebDescriptionError(undefined);
        setSelectedWebStory(undefined);
        setRendererMode(isComposeComponent ? COMPOSE_RENDERER : WEB_PLUGIN_RENDERER);
        if (!composePluginUrl || !composeEnvironmentSupported) return;

        void loadComposePreviewManifest(composePluginUrl)
            .then((plugin) => {
                if (cancelled) return;
                const storedMetadata = latestConfig.current.getPreviewMetadata();
                const componentId =
                    storedMetadata.componentId &&
                    storedMetadata.storyId &&
                    plugin.manifest.components.includes(storedMetadata.componentId)
                        ? storedMetadata.componentId
                        : undefined;
                setComposePreviewMetadata(
                    componentId ? { componentId, storyId: storedMetadata.storyId!, owner: componentName } : undefined,
                );
                setMissingFromPlugin(isComposeComponent && !componentId);
            })
            .catch(() => {
                if (!cancelled) setComposePreviewMetadata(undefined);
            });

        return () => {
            cancelled = true;
        };
    }, [componentName, composePluginUrl, composeEnvironmentSupported, isComposeComponent]);
    const webPayloadCache = useRef<{ key: string; payload: PreviewPayloadInput }>();
    const webAssembly = useMemo(() => {
        if (!isWebComponent || activeRenderer !== 'web-plugin' || webPlugin.status !== 'available' || !isResolved) {
            return undefined;
        }
        if (webWaiting) return undefined;
        if (relatedReason) return { error: relatedReason };
        const description = currentWebDescription;
        // Значения по умолчанию в payload не нужны: плагин сам берёт их из story.
        const storyProps = description
            ? Object.fromEntries(
                  Object.entries(webExampleProps).filter(
                      ([name, value]) =>
                          description.properties.find((property) => property.name === name)?.defaultValue !== value,
                  ),
              )
            : {};
        const result = assembleWebPreviewPayload({
            config,
            theme,
            args,
            themeMode: String(themeMode.value),
            storyId: webStoryId ?? description?.storyId ?? DEFAULT_WEB_STORY_ID,
            storyProps,
            backgroundToken: surfaceToken,
            view,
            designSystem,
            relatedConfigs,
            describedRelated,
        });
        if (!result.ok) return { error: result.diagnostics[0]?.message ?? 'payload не собран' };
        // Объект меняется только вместе с содержимым: каждый новый объект уходит в плагин отдельным payload.
        const key = JSON.stringify(result.payload);
        if (webPayloadCache.current?.key !== key) webPayloadCache.current = { key, payload: result.payload };
        return { payload: webPayloadCache.current.payload };
    }, [
        isWebComponent,
        activeRenderer,
        webPlugin.status,
        args,
        isResolved,
        surfaceToken,
        view,
        componentName,
        config,
        config.getRevision(),
        theme,
        theme.getRevision(),
        themeMode,
        currentWebDescription,
        webExampleProps,
        webStoryId,
        designSystem,
        relatedConfigs,
        webWaiting,
        relatedReason,
        describedRelated,
    ]);

    const onComposeDescription = useCallback((description: PreviewComponentDescription) => {
        setComposeDescriptionError(undefined);
        setComposeDescription((previousDescription) => {
            setComposeExampleProps((previousValues) =>
                describedValues(previousDescription, previousValues, description),
            );
            return description;
        });
    }, []);
    const onComposeExampleChange = useCallback(
        (change: import('../../../../composePreview/types').PreviewExampleChange) => {
            if (!composeDescription) return;
            const known = new Map(composeDescription.properties.map((property) => [property.name, property]));
            const changes = Object.fromEntries(
                Object.entries(change.props).filter(([name, value]) => {
                    const property = known.get(name);
                    if (!property) return false;
                    if (property.type === 'singleChoice')
                        return typeof value === 'string' && property.variants.includes(value);
                    return (
                        typeof value ===
                        (property.type === 'int' || property.type === 'float' ? 'number' : property.type)
                    );
                }),
            );
            setComposeExampleProps((current) =>
                Object.entries(changes).every(([name, value]) => current[name] === value)
                    ? current
                    : { ...current, ...changes },
            );
        },
        [composeDescription],
    );
    const onComposeDescriptionError = useCallback((error: Error) => {
        setComposeDescription(undefined);
        setComposeExampleProps({});
        setComposeDescriptionError(error.message);
    }, []);
    // Панель аргументов story web-плагина строится по его ответу `describe`, как у Compose.
    const onWebDescription = useCallback((description: PreviewComponentDescription) => {
        setWebDescriptionError(undefined);
        // Список общий для всех story компонента: он переживает ошибку описания другой story.
        if (description.relatedComponents) {
            setKnownRelated({ owner: description.componentId, names: description.relatedComponents });
        }
        if (description.stories) {
            setWebStories({ owner: description.componentId, items: description.stories });
        }
        setWebDescription((previousDescription) => {
            setWebExampleProps((previousValues) => describedValues(previousDescription, previousValues, description));
            return description;
        });
    }, []);
    const onWebDescriptionError = useCallback((error: Error) => {
        setWebDescription(undefined);
        setWebExampleProps({});
        setWebDescriptionError({ owner: componentNameRef.current, message: error.message });
    }, []);

    // Выбор story web-плагина: аргументы прежней story в новую не переносятся, панель строится заново по её `describe`.
    // Выбор показывает инспектор первой строкой «Предпросмотра»: поверх превью его закрывал слой iframe плагина.
    const currentWebStoryId = webStoryId ?? webDescription?.storyId;
    const onWebStorySelect = useCallback(
        (id: string) => {
            if (id === currentWebStoryId) return;
            setSelectedWebStory({ owner: componentName, id });
            setWebExampleProps({});
        },
        [componentName, currentWebStoryId],
    );

    // Аргументы story показывает инспектор: превью отдаёт ему описание активного рендерера, значения и их изменение.
    // Аргумент с именем вариации не показывается — его значение задаёт выбор в «Variants».
    const onComposeArg = useCallback(
        (name: string, value: StoryArgValue) => setComposeExampleProps((current) => ({ ...current, [name]: value })),
        [],
    );
    const onWebArg = useCallback(
        (name: string, value: StoryArgValue) => setWebExampleProps((current) => ({ ...current, [name]: value })),
        [],
    );
    const variationKey = [...variationNames].map((name) => name.toLowerCase()).join(',');
    const storyArgs = useMemo<StoryArgs | undefined>(() => {
        const scope = activeRenderer === 'compose' ? 'compose' : activeRenderer === 'web-plugin' ? 'web' : undefined;
        const description =
            scope === 'compose'
                ? composeDescription
                : scope === 'web'
                  ? currentWebDescription
                  : undefined;
        // Значение списка — выбранная пользователем история: она видна сразу, до ответа плагина на `describe`.
        const stories =
            scope === 'web' && webStories?.owner === componentName && webStories.items.length > 1
                ? {
                      items: webStories.items,
                      selected: currentWebStoryId ?? webStories.items[0].id,
                      onSelect: onWebStorySelect,
                  }
                : undefined;
        if (!scope || (!description && !stories)) return undefined;
        const hidden = new Set(variationKey.split(','));
        return {
            key: `${scope}:${componentName}:${description?.storyId ?? currentWebStoryId}`,
            // Описание выбранной истории завершилось ошибкой: остаётся только выбор истории.
            properties: (description?.properties ?? []).filter(
                (property) => !hidden.has(property.name.toLowerCase()),
            ),
            values: scope === 'compose' ? composeExampleProps : webExampleProps,
            onChange: scope === 'compose' ? onComposeArg : onWebArg,
            ...(stories ? { stories } : {}),
        };
    }, [
        activeRenderer,
        componentName,
        composeDescription,
        composeExampleProps,
        onComposeArg,
        onWebArg,
        currentWebStoryId,
        onWebStorySelect,
        variationKey,
        currentWebDescription,
        webExampleProps,
        webStories,
    ]);
    useEffect(() => onStoryArgsChange?.(storyArgs), [onStoryArgsChange, storyArgs]);
    useEffect(() => () => onStoryArgsChange?.(undefined), [onStoryArgsChange]);

    const webPayload = webAssembly?.payload;
    // Отладочный блок с payload: только в debug-режиме и только для рендереров-плагинов.
    const debugPayloads: Record<string, PreviewPayloadInput | undefined> = {
        compose: currentComposePayload,
        'web-plugin': webPayload,
    };
    const debugPayload = debugPayloads[activeRenderer];
    const webUnavailableReason = webPlugin.status === 'unavailable' ? webPlugin.reason : webAssembly?.error;
    const showPayloadDebug = debugMode && Boolean(debugPayload);

    const previewViews: Record<string, ReactNode> = {
        compose:
            composePluginUrl && composeEnvironmentSupported ? (
                <>
                    {!missingFromPlugin && (currentComposePayload || (isComposeComponent && !composeDiagnostic)) ? (
                        // Iframe плагина живёт в хосте раздела: область только показывает его над собой.
                        <ComposePreviewSlot
                            pluginUrl={composePluginUrl}
                            owner={composeOwner}
                            payload={currentComposePayload}
                            onExampleChange={onComposeExampleChange}
                            onDescription={onComposeDescription}
                            onDescriptionError={onComposeDescriptionError}
                        />
                    ) : null}
                    {composeDiagnostic && <div role="alert">{composeDiagnostic}</div>}
                </>
            ) : null,
        'web-plugin':
            isWebComponent && webUnavailableReason ? (
                <StyledPreviewUnavailable role="alert" data-testid="preview-unavailable">
                    Превью недоступно: {webUnavailableReason}
                </StyledPreviewUnavailable>
            ) : webPlugin.status === 'available' ? (
                <>
                    {/* Iframe web-плагина живёт в хосте web-платформы раздела, независимо от Compose. Область не
                        размонтируется, пока нет payload: она показывает загрузку и описывает компонент по
                        `componentId`, а новая область стала бы новым получателем и повторила бы `describe`. */}
                    <ComposePreviewSlot
                        platform="web"
                        pluginUrl={webPlugin.pluginUrl}
                        owner={composeOwner}
                        payload={webPayload}
                        componentId={componentName}
                        storyId={webStoryId}
                        onDescription={onWebDescription}
                        onDescriptionError={onWebDescriptionError}
                    />
                    {currentDescriptionError && <div role="alert">{currentDescriptionError}</div>}
                </>
            ) : null,
    };

    return (
        <Root>
            <StyledPreviewShadow $scrollable={showPayloadDebug}>
                <PreviewEnvironmentBar
                    title={title}
                    platform={isComposeComponent ? 'compose' : 'web'}
                    platforms={platforms}
                    onPlatformSelect={onPlatformSelect}
                    views={PREVIEW_VIEWS}
                    view={view}
                    onViewSelect={setView}
                    themeMode={themeMode}
                    themeModes={themeModeList}
                    onThemeModeSelect={onUpdateThemeMode}
                    renderers={
                        isComposeComponent
                            ? undefined
                            : { items: rendererModes, selected: activeRendererItem, onSelect: setRendererMode }
                    }
                />
                {hasComposeMetadata && !composeEnvironmentSupported && (
                    <div role="status">Compose-preview недоступен в этом браузере.</div>
                )}
                <StyledComponentWrapper background={surfaceColor}>
                    {locationStatus.loading ? (
                        <div role="status">Загрузка preview…</div>
                    ) : locationStatus.error ? (
                        <StyledPreviewUnavailable role="alert" data-testid="preview-unavailable">
                            Превью недоступно: {locationStatus.error}
                        </StyledPreviewUnavailable>
                    ) : (
                        previewViews[activeRenderer]
                    )}
                </StyledComponentWrapper>
                {showPayloadDebug && debugPayload && <ComposePayloadDebug payload={debugPayload} />}
            </StyledPreviewShadow>
        </Root>
    );
};

/**
 * Значения аргументов story по новому описанию плагина: прежнее значение сохраняется, если описание того же компонента
 * и свойство не поменяло тип и варианты, иначе берётся значение по умолчанию.
 */
const describedValues = (
    previousDescription: PreviewComponentDescription | undefined,
    previousValues: ExampleValues,
    description: PreviewComponentDescription,
): ExampleValues => {
    const previousByName = new Map(previousDescription?.properties.map((property) => [property.name, property]));
    return Object.fromEntries(
        description.properties.map((property) => {
            const previousProperty = previousByName.get(property.name);
            const previousValue = previousValues[property.name];
            const compatible =
                previousDescription?.componentId === description.componentId &&
                previousProperty?.type === property.type &&
                (property.type !== 'singleChoice' ||
                    (previousProperty?.type === 'singleChoice' &&
                        previousProperty.variants.join('\0') === property.variants.join('\0'))) &&
                isCompatibleComposeValue(property, previousValue);
            return [property.name, compatible ? previousValue : property.defaultValue];
        }),
    );
};

const isCompatibleComposeValue = (
    property: PreviewExamplePropertyDescription,
    value: unknown,
): value is string | number | boolean => {
    if (property.type === 'string') return typeof value === 'string';
    if (property.type === 'boolean') return typeof value === 'boolean';
    if (property.type === 'int') return typeof value === 'number' && Number.isInteger(value);
    if (property.type === 'float') return typeof value === 'number' && Number.isFinite(value);
    return typeof value === 'string' && property.variants.includes(value);
};
