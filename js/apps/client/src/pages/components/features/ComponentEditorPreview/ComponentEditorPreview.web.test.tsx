import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { useEffect, type ReactNode } from 'react';
import { MemoryRouter } from 'react-router-dom';
import { ComposePreviewHostProvider } from '../../../../composePreview';
import { useCorePreview } from '../../../../composePreview/useCorePreview';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type {
    PreviewComponentDescription,
    PreviewPayloadInput,
    WebPreviewPayloadOptions,
} from '../../../../composePreview';
import { ComponentEditorPreview } from './ComponentEditorPreview';
import { withStoryArgs } from './storyArgsTestHarness';

const WEB_PLUGIN_URL = 'http://localhost:3011/';

const description: PreviewComponentDescription = {
    protocolVersion: 1,
    componentId: 'Button',
    storyId: 'Default',
    properties: [
        { type: 'string', name: 'text', defaultValue: 'Hello' },
        { type: 'boolean', name: 'disabled', defaultValue: false },
        { type: 'singleChoice', name: 'stretching', defaultValue: 'auto', variants: ['auto', 'filled', 'fixed'] },
    ],
};

const pluginState = vi.hoisted(() => ({
    /** Прямой адрес из сборки (`VITE_WEB_PREVIEW_PLUGIN_URL`). */
    webUrl: undefined as string | undefined,
    /** Ответ бэкенда на `web-preview/plugin`: адрес, `undefined` (`404`) или ошибка. */
    fetchDescriptor: vi.fn(),
    wasmSupported: true,
    loadManifest: vi.fn(),
    slots: [] as Array<{ platform?: string; payload?: unknown; storyId?: string; componentId?: string }>,
    /** Ответ плагина на `describe` с этим `storyId`. */
    describe: undefined as undefined | ((storyId?: string) => PreviewComponentDescription),
    /** Плагин ещё не ответил на `describe`. */
    holdDescription: false,
    /** Плагин ответил на `describe` ошибкой. */
    describeError: undefined as string | undefined,
    /** Аргументы сборки web-payload: payload собирает общий ассемблер, здесь проверяется вход и путь до плагина. */
    webAssemblies: [] as WebPreviewPayloadOptions[],
    webFailure: undefined as string | undefined,
}));

vi.mock('../../../../composePreview', async (importOriginal) => {
    const actual = await importOriginal<typeof import('../../../../composePreview')>();
    return {
        ...actual,
        isComposePreviewEnvironmentSupported: () => pluginState.wasmSupported,
        loadComposePreviewManifest: (url: string, platform?: string) => pluginState.loadManifest(url, platform),
        // Compose-payload здесь не нужен: адреса Compose-плагина нет.
        createComponentPreviewDraft: () => ({ ok: false, diagnostics: [] }),
        assembleWebPreviewPayload: (options: WebPreviewPayloadOptions) => {
            pluginState.webAssemblies.push(options);
            if (pluginState.webFailure) {
                return { ok: false, diagnostics: [{ code: 'missing_token', message: pluginState.webFailure }] };
            }
            const payload: PreviewPayloadInput = {
                protocolVersion: 1,
                platform: 'WEB',
                assets: [],
                theme: {},
                component: { id: options.config.getName(), variations: { view: 'accent' }, properties: {} },
                example: { id: options.storyId, props: options.storyProps },
                surface: { width: 360, height: 160, background: options.backgroundToken },
            };
            return { ok: true, payload };
        },
        ComposePreviewSlot: ({
            platform,
            payload,
            storyId,
            componentId,
            onDescription,
            onDescriptionError,
        }: {
            platform?: string;
            payload?: PreviewPayloadInput;
            storyId?: string;
            componentId?: string;
            onDescription?: (value: PreviewComponentDescription) => void;
            onDescriptionError?: (error: Error) => void;
        }) => {
            pluginState.slots.push({ platform, payload, storyId, componentId });
            // Плагин описывает запрошенный компонент: до payload — `componentId`, затем компонент payload.
            const described = payload?.component.id ?? componentId;
            // Ответ на `describe` приходит сообщением после отрисовки, как у настоящего плагина.
            useEffect(() => {
                if (pluginState.holdDescription) return;
                let cancelled = false;
                void Promise.resolve().then(() => {
                    if (cancelled) return;
                    if (pluginState.describeError) {
                        onDescriptionError?.(new Error(pluginState.describeError));
                        return;
                    }
                    const value = pluginState.describe?.(storyId) ?? description;
                    onDescription?.(described ? { ...value, componentId: described } : value);
                });
                return () => {
                    cancelled = true;
                };
            }, [onDescription, onDescriptionError, storyId, described]);
            return <div data-testid={`${platform ?? 'compose'}-frame`} />;
        },
    };
});

// Доступность выбранного web-плагина проверяет `useWebPreviewPluginAt` через внутренние модули.
vi.mock('../../../../composePreview/config', async (importOriginal) => ({
    ...(await importOriginal<typeof import('../../../../composePreview/config')>()),
    getWebPreviewPluginOverride: () => pluginState.webUrl,
}));
vi.mock('../../../../api/http', () => ({
    http: {
        get: async (url: string, options: unknown) => {
            const data = await pluginState.fetchDescriptor(url, options);
            if (!data) throw { isAxiosError: true, response: { status: 404 } };
            return { data };
        },
    },
}));
vi.mock('../../../../composePreview/manifest', async (importOriginal) => ({
    ...(await importOriginal<typeof import('../../../../composePreview/manifest')>()),
    loadComposePreviewManifest: (url: string, platform?: string) => pluginState.loadManifest(url, platform),
}));

vi.mock('../../../../modules/icons', () => ({
    useIconCatalog: () => ({ data: undefined }),
    iconPreviewAsset: () => undefined,
}));

vi.mock('../../../../hooks', async (importOriginal) => {
    const actual = await importOriginal<typeof import('../../../../hooks')>();
    return { ...actual, useInputDynamicWidth: () => [100] };
});

const accentStyle = { getID: () => 'style-accent', getName: () => 'accent', getProps: () => ({ getList: () => [] }) };
const viewVariation = {
    getID: () => 'view',
    getName: () => 'view',
    isFlag: () => false,
    getStyles: () => [accentStyle],
};
const configOf = (name: string, platform: 'web' | 'compose' = 'web') => ({
    getName: () => name,
    getVariations: () => [viewVariation],
    getInvariants: () => ({ getList: () => [] }),
    getRevision: () => 1,
    getPlatform: () => platform,
    getPreviewMetadata: () => ({ componentId: undefined, storyId: undefined }),
});
const theme = {
    getTokenValue: (_name: string, type: string) => (type === 'fontFamily' ? { name: 'SB Sans Text' } : '#FFFFFFFF'),
    getTokens: () => [],
    getRevision: () => 1,
};

/** Модель ДС для превью: параметры и данные компонентов (`configs` пусты, пока компонент не прочитан). */
const designSystemOf = (components: Array<{ name: string; configs: number }> = []) => ({
    getParameters: () => ({ projectId: 'project-1', designSystemId: 'ds-1' }),
    getComponentsData: () =>
        components.map(({ name, configs }) => ({
            name,
            sources: { configs: Array.from({ length: configs }, (_, index) => ({ id: `${name}-${index}` })) },
        })),
});
const designSystem = designSystemOf();

const SelectedWebPreview = ({ children, enabled }: { children: ReactNode; enabled: boolean }) => {
    const selected = useCorePreview('web', designSystem.getParameters(), enabled);
    return (
        <ComposePreviewHostProvider
            platform="web"
            pluginUrl={selected.pluginUrl}
            scope={selected.key}
            error={selected.error}
            loading={selected.loading}
        >
            {children}
        </ComposePreviewHostProvider>
    );
};

const previewElement = (
    config = configOf('Button'),
    options: {
        designSystem?: ReturnType<typeof designSystemOf>;
        onLoadComponent?: (route: string) => Promise<void>;
    } = {},
) => (
    <MemoryRouter>
        <SelectedWebPreview enabled={config.getPlatform() === 'web'}>
            {withStoryArgs(
                <ComponentEditorPreview
                    config={config as never}
                    theme={theme as never}
                    designSystem={(options.designSystem ?? designSystem) as never}
                    onLoadComponent={options.onLoadComponent}
                    args={{ view: 'style-accent' }}
                    themeModeList={[{ label: 'Тёмный', value: 'dark' }]}
                    themeMode={{ label: 'Тёмный', value: 'dark' }}
                    onUpdateThemeMode={vi.fn()}
                    title="Preview"
                    platforms={[]}
                    onPlatformSelect={vi.fn()}
                />,
            )}
        </SelectedWebPreview>
    </MemoryRouter>
);

const lastWebPayload = () =>
    pluginState.slots.filter((slot) => slot.platform === 'web' && slot.payload).at(-1)?.payload as
        | PreviewPayloadInput
        | undefined;

describe('ComponentEditorPreview web plugin', () => {
    beforeEach(() => {
        pluginState.webUrl = WEB_PLUGIN_URL;
        pluginState.fetchDescriptor = vi.fn();
        pluginState.wasmSupported = true;
        pluginState.loadManifest = vi.fn().mockResolvedValue({ manifest: { platform: 'web', components: ['Button'] } });
        pluginState.slots = [];
        pluginState.describe = undefined;
        pluginState.holdDescription = false;
        pluginState.describeError = undefined;
        pluginState.webAssemblies = [];
        pluginState.webFailure = undefined;
    });
    afterEach(() => {
        cleanup();
        localStorage.removeItem('debug_mode');
    });

    it('renders a web component listed by the web plugin manifest through the web host slot', async () => {
        render(previewElement());

        expect(await screen.findByTestId('web-frame')).toBeInTheDocument();
        expect(pluginState.loadManifest).toHaveBeenCalledWith(WEB_PLUGIN_URL, 'web');
        // React-рендерера нет: без Compose-метаданных переключателя рендереров тоже нет.
        expect(screen.queryByText('React')).not.toBeInTheDocument();
        expect(screen.queryByRole('button', { name: /^Рендерер/ })).not.toBeInTheDocument();

        // Ждём асинхронную сборку payload после появления слота.
        await waitFor(() => {
            expect(lastWebPayload()).toMatchObject({
                platform: 'WEB',
                component: { id: 'Button', variations: { view: 'accent' } },
                example: { id: 'Default', props: {} },
                surface: { background: 'dark.background.default.primary' },
            });
        });
        expect(lastWebPayload()).not.toHaveProperty('web');
        expect(pluginState.webAssemblies.at(-1)).toMatchObject({
            args: { view: 'style-accent' },
            themeMode: 'dark',
            backgroundToken: 'dark.background.default.primary',
        });
    });

    it('builds the story controls from the plugin description and sends only changed values', async () => {
        render(previewElement());
        await screen.findByTestId('web-frame');

        for (const label of ['Text', 'Disabled', 'Stretching']) {
            expect(await screen.findByText(label)).toBeInTheDocument();
        }
        // Вариации задаёт «Variants»: среди аргументов story их нет.
        expect(screen.queryByText('View')).not.toBeInTheDocument();
        expect(lastWebPayload()?.example.props).toEqual({});

        fireEvent.change(await screen.findByDisplayValue('Hello'), { target: { value: 'Купить' } });

        await waitFor(() => expect(lastWebPayload()?.example).toEqual({ id: 'Default', props: { text: 'Купить' } }));
        expect(lastWebPayload()?.component.variations).toEqual({ view: 'accent' });
    });

    it('keeps the story arguments when another configuration of the same component opens', async () => {
        const view = render(withStoryArgs(previewElement(configOf('Button'))));
        expect(await screen.findByText('Stretching')).toBeInTheDocument();

        // Другая конфигурация или перечитанный компонент — новый экземпляр модели того же компонента.
        view.rerender(withStoryArgs(previewElement(configOf('Button'))));

        expect(await screen.findByText('Stretching')).toBeInTheDocument();
        expect(screen.getByDisplayValue('Hello')).toBeInTheDocument();
    });

    it('hides a story argument that has the name of a component variation', async () => {
        pluginState.describe = () => ({
            ...description,
            properties: [
                ...description.properties,
                { type: 'singleChoice', name: 'view', defaultValue: 'default', variants: ['default', 'accent'] },
            ],
        });

        render(previewElement());

        expect(await screen.findByText('Stretching')).toBeInTheDocument();
        expect(screen.queryByRole('combobox', { name: 'View' })).not.toBeInTheDocument();
    });

    it('switches the plugin story: describes it by storyId, resets its arguments and sends its example.id', async () => {
        const stories = [
            { id: 'Default', name: 'Default' },
            { id: 'WithIcon', name: 'WithIcon' },
        ];
        const describeStory = vi.fn(
            (storyId?: string): PreviewComponentDescription =>
                storyId === 'WithIcon'
                    ? {
                          protocolVersion: 1,
                          componentId: 'Button',
                          storyId: 'WithIcon',
                          stories,
                          properties: [
                              { type: 'string', name: 'text', defaultValue: 'Icon' },
                              { type: 'boolean', name: 'iconRight', defaultValue: true },
                          ],
                      }
                    : { ...description, stories },
        );
        pluginState.describe = describeStory;

        render(previewElement());
        await screen.findByTestId('web-frame');
        const storyChoice = await screen.findByRole('combobox', { name: 'История' });
        expect(storyChoice).toHaveValue('Default');
        expect(describeStory).toHaveBeenLastCalledWith(undefined);

        fireEvent.change(await screen.findByDisplayValue('Hello'), { target: { value: 'Купить' } });
        await waitFor(() => expect(lastWebPayload()?.example).toEqual({ id: 'Default', props: { text: 'Купить' } }));

        fireEvent.change(storyChoice, { target: { value: 'WithIcon' } });

        await waitFor(() => expect(describeStory).toHaveBeenLastCalledWith('WithIcon'));
        expect(pluginState.slots.at(-1)?.storyId).toBe('WithIcon');
        // Аргументы прежней story не переносятся: строки новой story — значения по умолчанию из её описания.
        expect(await screen.findByDisplayValue('Icon')).toBeInTheDocument();
        expect(screen.getByText('Icon right')).toBeInTheDocument();
        expect(screen.queryByText('Stretching')).not.toBeInTheDocument();
        expect(screen.queryByDisplayValue('Купить')).not.toBeInTheDocument();
        await waitFor(() => expect(lastWebPayload()?.example).toEqual({ id: 'WithIcon', props: {} }));
    });

    it('shows the chosen story while the plugin describes it and keeps the choice after a describe error', async () => {
        const stories = [
            { id: 'Default', name: 'Default' },
            { id: 'WithIcon', name: 'WithIcon' },
        ];
        const describeStory = vi.fn((storyId?: string): PreviewComponentDescription => ({
            ...description,
            storyId: storyId ?? 'Default',
            stories,
        }));
        pluginState.describe = describeStory;

        render(previewElement());
        const storyChoice = await screen.findByRole('combobox', { name: 'История' });
        expect(storyChoice).toHaveValue('Default');

        // Плагин ещё не ответил: список уже показывает выбранную историю.
        pluginState.holdDescription = true;
        fireEvent.change(storyChoice, { target: { value: 'WithIcon' } });
        await waitFor(() => expect(pluginState.slots.at(-1)?.storyId).toBe('WithIcon'));
        expect(screen.getByRole('combobox', { name: 'История' })).toHaveValue('WithIcon');
        // Поля прежней истории скрыты и в payload новой не попадают.
        expect(screen.queryByDisplayValue('Hello')).not.toBeInTheDocument();
        await waitFor(() => expect(lastWebPayload()?.example).toEqual({ id: 'WithIcon', props: {} }));

        // Описание выбранной истории завершилось ошибкой: к рабочей истории можно вернуться.
        pluginState.holdDescription = false;
        pluginState.describeError = 'WithIcon description failed';
        fireEvent.change(screen.getByRole('combobox', { name: 'История' }), { target: { value: 'Default' } });
        fireEvent.change(await screen.findByRole('combobox', { name: 'История' }), { target: { value: 'WithIcon' } });
        await waitFor(() => expect(screen.queryByDisplayValue('Hello')).not.toBeInTheDocument());
        expect(screen.getByRole('combobox', { name: 'История' })).toHaveValue('WithIcon');

        pluginState.describeError = undefined;
        fireEvent.change(screen.getByRole('combobox', { name: 'История' }), { target: { value: 'Default' } });
        await waitFor(() => expect(describeStory).toHaveBeenLastCalledWith('Default'));
        expect(await screen.findByDisplayValue('Hello')).toBeInTheDocument();
        expect(screen.getByRole('combobox', { name: 'История' })).toHaveValue('Default');
    });

    it('does not offer a story choice for a component with a single plugin story', async () => {
        pluginState.describe = () => ({ ...description, stories: [{ id: 'Default', name: 'Default' }] });

        render(previewElement());

        expect(await screen.findByText('Text')).toBeInTheDocument();
        expect(screen.queryByRole('combobox', { name: 'История' })).not.toBeInTheDocument();
        expect(pluginState.slots.at(-1)?.storyId).toBeUndefined();
    });

    it('loads the web plugin without a WebAssembly check', async () => {
        pluginState.wasmSupported = false;

        render(previewElement());

        expect(await screen.findByTestId('web-frame')).toBeInTheDocument();
        expect(screen.queryByRole('status')).not.toBeInTheDocument();
    });

    it('uses the direct address without asking the backend', async () => {
        render(previewElement());

        expect(await screen.findByTestId('web-frame')).toBeInTheDocument();
        expect(pluginState.fetchDescriptor).not.toHaveBeenCalled();
    });

    it('takes the web plugin address from the backend without the direct address', async () => {
        pluginState.webUrl = undefined;
        const backendUrl = 'http://localhost:9000/web-preview/builds/0123456789ab/';
        pluginState.fetchDescriptor.mockResolvedValue({ buildId: '0123456789ab', pluginUrl: backendUrl });

        render(previewElement());

        expect(await screen.findByTestId('web-frame')).toBeInTheDocument();
        expect(pluginState.fetchDescriptor).toHaveBeenCalledWith(
            '/api/projects/project-1/design-systems/ds-1/preview/web',
            expect.anything(),
        );
        expect(pluginState.loadManifest).toHaveBeenCalledWith(backendUrl, 'web');
    });

    it('asks the backend once when the user switches between web components', async () => {
        pluginState.webUrl = undefined;
        pluginState.loadManifest = vi
            .fn()
            .mockResolvedValue({ manifest: { platform: 'web', components: ['Button', 'Checkbox'] } });
        pluginState.fetchDescriptor.mockResolvedValue({ buildId: '0123456789ab', pluginUrl: 'https://plugins.test/' });

        const { rerender } = render(previewElement());
        await screen.findByTestId('web-frame');
        rerender(previewElement(configOf('Checkbox')));
        await waitFor(() => expect(pluginState.webAssemblies.at(-1)?.config.getName()).toBe('Checkbox'));

        expect(pluginState.fetchDescriptor).toHaveBeenCalledTimes(1);
    });

    it('shows «Превью недоступно» when the web plugin is not published and keeps the environment bar', async () => {
        pluginState.webUrl = undefined;
        pluginState.fetchDescriptor.mockResolvedValue(undefined);

        render(previewElement());

        expect(await screen.findByTestId('preview-unavailable')).toHaveTextContent(
            'Превью недоступно: Для выбранного Core пока нет preview',
        );
        expect(screen.getByRole('switch', { name: 'Тёмная тема' })).toBeInTheDocument();
        expect(screen.queryByTestId('web-frame')).not.toBeInTheDocument();
        expect(pluginState.loadManifest).not.toHaveBeenCalled();
    });

    it('shows «Превью недоступно» with the reason when the backend request fails', async () => {
        pluginState.webUrl = undefined;
        pluginState.fetchDescriptor.mockRejectedValue(new Error('Network Error'));

        render(previewElement());

        expect(await screen.findByRole('alert')).toHaveTextContent('Не удалось загрузить preview');
        expect(screen.queryByText('Для выбранного Core пока нет preview')).not.toBeInTheDocument();
        expect(screen.getByRole('switch', { name: 'Тёмная тема' })).toBeInTheDocument();
        expect(pluginState.loadManifest).not.toHaveBeenCalled();
    });

    it('shows «Превью недоступно» when the manifest does not list the component', async () => {
        render(previewElement(configOf('Checkbox')));

        expect(await screen.findByTestId('preview-unavailable')).toHaveTextContent(
            'компонент Checkbox не зарегистрирован в web-плагине',
        );
        expect(screen.queryByTestId('web-frame')).not.toBeInTheDocument();
        expect(screen.getByRole('switch', { name: 'Тёмная тема' })).toBeInTheDocument();
    });

    it('shows «Превью недоступно» with the reason when the manifest is rejected', async () => {
        pluginState.loadManifest = vi
            .fn()
            .mockRejectedValue(new Error('unsupported platform: expected web, got compose'));

        render(previewElement());

        expect(await screen.findByTestId('preview-unavailable')).toHaveTextContent(
            'манифест web-плагина не загрузился: unsupported platform: expected web, got compose',
        );
        expect(screen.queryByTestId('web-frame')).not.toBeInTheDocument();
    });

    it('shows the assembly diagnostic instead of the frame when the payload cannot be built', async () => {
        pluginState.webFailure = 'Theme token surface.x is missing';

        render(previewElement());

        expect(await screen.findByTestId('preview-unavailable')).toHaveTextContent(
            'Превью недоступно: Theme token surface.x is missing',
        );
        expect(screen.queryByTestId('web-frame')).not.toBeInTheDocument();
    });

    it('offers no React renderer in the debug mode and shows the WEB payload', async () => {
        localStorage.setItem('debug_mode', 'true');

        render(previewElement());

        expect(await screen.findByTestId('web-frame')).toBeInTheDocument();
        expect(screen.queryByText('React')).not.toBeInTheDocument();
        expect(screen.getByTestId('compose-payload-debug')).toBeInTheDocument();
    });

    it('describes the component before the first payload and assembles nothing until the description', async () => {
        pluginState.holdDescription = true;

        render(previewElement());

        expect(await screen.findByTestId('web-frame')).toBeInTheDocument();
        expect(pluginState.slots.at(-1)).toMatchObject({ platform: 'web', componentId: 'Button', payload: undefined });
        expect(pluginState.webAssemblies).toEqual([]);
    });

    it('loads a related component named by the description before the payload', async () => {
        pluginState.loadManifest = vi
            .fn()
            .mockResolvedValue({ manifest: { platform: 'web', components: ['AvatarGroup'] } });
        pluginState.describe = () => ({ ...description, componentId: 'AvatarGroup', relatedComponents: ['Avatar'] });
        let finishLoad!: () => void;
        const onLoadComponent = vi.fn(() => new Promise<void>((resolve) => (finishLoad = resolve)));
        const config = configOf('AvatarGroup');
        const unloaded = designSystemOf([{ name: 'Avatar', configs: 0 }]);

        const view = render(previewElement(config, { designSystem: unloaded, onLoadComponent }));

        await waitFor(() => expect(onLoadComponent).toHaveBeenCalledWith('Avatar'));
        expect(pluginState.webAssemblies).toEqual([]);

        // Чтение влило данные Avatar: модель ДС пересоздана, а затем чтение завершилось.
        const loaded = designSystemOf([{ name: 'Avatar', configs: 1 }]);
        view.rerender(previewElement(config, { designSystem: loaded, onLoadComponent }));
        finishLoad();

        await waitFor(() => expect(lastWebPayload()?.component.id).toBe('AvatarGroup'));
        expect(pluginState.webAssemblies.at(-1)?.describedRelated).toEqual(['Avatar']);
        expect(onLoadComponent).toHaveBeenCalledTimes(1);
    });

    it('does not load a related component that already has configurations', async () => {
        pluginState.describe = () => ({ ...description, relatedComponents: ['Chip'] });
        const onLoadComponent = vi.fn().mockResolvedValue(undefined);

        render(
            previewElement(configOf('Button'), {
                designSystem: designSystemOf([{ name: 'Chip', configs: 2 }]),
                onLoadComponent,
            }),
        );

        await waitFor(() => expect(pluginState.webAssemblies.at(-1)?.describedRelated).toEqual(['Chip']));
        expect(onLoadComponent).not.toHaveBeenCalled();
    });

    it('shows the missing related component instead of sending the payload', async () => {
        pluginState.describe = () => ({ ...description, relatedComponents: ['Avatar'] });
        const onLoadComponent = vi.fn().mockResolvedValue(undefined);

        render(previewElement(configOf('Button'), { designSystem: designSystemOf(), onLoadComponent }));

        expect(await screen.findByTestId('preview-unavailable')).toHaveTextContent(
            'Превью недоступно: для превью нужны компоненты, которых нет в дизайн-системе: Avatar',
        );
        expect(pluginState.webAssemblies).toEqual([]);
        expect(onLoadComponent).not.toHaveBeenCalled();
    });

    it('treats a related component without configurations after the read as missing', async () => {
        pluginState.describe = () => ({ ...description, relatedComponents: ['Chip'] });
        const onLoadComponent = vi.fn().mockResolvedValue(undefined);

        render(
            previewElement(configOf('Button'), {
                designSystem: designSystemOf([{ name: 'Chip', configs: 0 }]),
                onLoadComponent,
            }),
        );

        expect(await screen.findByTestId('preview-unavailable')).toHaveTextContent(
            'для превью нужны компоненты, которых нет в дизайн-системе: Chip',
        );
        expect(onLoadComponent).toHaveBeenCalledTimes(1);
        expect(pluginState.webAssemblies).toEqual([]);
    });

    it('assembles the payload from the design system when the description fails', async () => {
        pluginState.describeError = 'Preview plugin returned malformed related components';

        render(previewElement());

        expect(await screen.findByText('Preview plugin returned malformed related components')).toBeInTheDocument();
        await waitFor(() => expect(lastWebPayload()?.component.id).toBe('Button'));
        expect(pluginState.webAssemblies.at(-1)?.describedRelated).toBeUndefined();
    });

    it('does not let a description error of the previous component release the payload of the next one', async () => {
        pluginState.loadManifest = vi
            .fn()
            .mockResolvedValue({ manifest: { platform: 'web', components: ['Button', 'Checkbox'] } });
        pluginState.describeError = 'Button description failed';

        const view = render(previewElement());
        expect(await screen.findByText('Button description failed')).toBeInTheDocument();

        pluginState.describeError = undefined;
        pluginState.holdDescription = true;
        pluginState.webAssemblies = [];
        view.rerender(previewElement(configOf('Checkbox')));

        await waitFor(() => expect(pluginState.slots.at(-1)?.componentId).toBe('Checkbox'));
        expect(screen.queryByText('Button description failed')).not.toBeInTheDocument();
        expect(pluginState.webAssemblies.filter((options) => options.config.getName() === 'Checkbox')).toEqual([]);
    });

    it('reports a failed read of a related component apart from a missing one', async () => {
        pluginState.describe = () => ({ ...description, relatedComponents: ['Chip'] });
        const onLoadComponent = vi.fn().mockRejectedValue(new Error('Network Error'));

        render(
            previewElement(configOf('Button'), {
                designSystem: designSystemOf([{ name: 'Chip', configs: 0 }]),
                onLoadComponent,
            }),
        );

        expect(await screen.findByTestId('preview-unavailable')).toHaveTextContent(
            'Превью недоступно: не удалось прочитать компоненты, нужные превью: Chip',
        );
        expect(screen.queryByText(/нет в дизайн-системе/)).not.toBeInTheDocument();
        expect(onLoadComponent).toHaveBeenCalledTimes(1);
        expect(pluginState.webAssemblies).toEqual([]);
    });

    it('does not read related components again when the story changes', async () => {
        const stories = [
            { id: 'Default', name: 'Default' },
            { id: 'Wrapped', name: 'Wrapped' },
        ];
        pluginState.describe = (storyId) => ({
            ...description,
            storyId: storyId ?? 'Default',
            stories,
            relatedComponents: ['Chip'],
        });
        const config = configOf('Button');
        let finishLoad!: () => void;
        const onLoadComponent = vi.fn(() => new Promise<void>((resolve) => (finishLoad = resolve)));

        const view = render(
            previewElement(config, { designSystem: designSystemOf([{ name: 'Chip', configs: 0 }]), onLoadComponent }),
        );
        await waitFor(() => expect(onLoadComponent).toHaveBeenCalledWith('Chip'));
        view.rerender(
            previewElement(config, { designSystem: designSystemOf([{ name: 'Chip', configs: 1 }]), onLoadComponent }),
        );
        finishLoad();
        await waitFor(() => expect(lastWebPayload()?.example.id).toBe('Default'));

        fireEvent.change(await screen.findByRole('combobox', { name: 'История' }), { target: { value: 'Wrapped' } });

        await waitFor(() => expect(lastWebPayload()?.example.id).toBe('Wrapped'));
        expect(onLoadComponent).toHaveBeenCalledTimes(1);
        expect(pluginState.webAssemblies.at(-1)?.describedRelated).toEqual(['Chip']);
    });

    it('keeps the known related components when another story fails to describe', async () => {
        const stories = [
            { id: 'Default', name: 'Default' },
            { id: 'Wrapped', name: 'Wrapped' },
        ];
        pluginState.describe = (storyId) => {
            if (storyId === 'Wrapped') throw new Error('unused');
            return { ...description, stories, relatedComponents: ['Chip'] };
        };

        render(previewElement(configOf('Button'), { designSystem: designSystemOf([{ name: 'Chip', configs: 1 }]) }));
        await waitFor(() => expect(pluginState.webAssemblies.at(-1)?.describedRelated).toEqual(['Chip']));

        pluginState.describeError = 'Wrapped description failed';
        fireEvent.change(await screen.findByRole('combobox', { name: 'История' }), { target: { value: 'Wrapped' } });

        expect(await screen.findByText('Wrapped description failed')).toBeInTheDocument();
        await waitFor(() => expect(lastWebPayload()?.example.id).toBe('Wrapped'));
        expect(pluginState.webAssemblies.at(-1)?.describedRelated).toEqual(['Chip']);
    });

    it('ignores a related read of the previous component after switching components', async () => {
        pluginState.loadManifest = vi
            .fn()
            .mockResolvedValue({ manifest: { platform: 'web', components: ['ChipGroup', 'Checkbox'] } });
        pluginState.describe = () => ({ ...description, relatedComponents: ['Chip'] });
        let finishLoad!: () => void;
        const onLoadComponent = vi.fn(() => new Promise<void>((resolve) => (finishLoad = resolve)));
        const unloaded = designSystemOf([{ name: 'Chip', configs: 0 }]);

        const view = render(previewElement(configOf('ChipGroup'), { designSystem: unloaded, onLoadComponent }));
        await waitFor(() => expect(onLoadComponent).toHaveBeenCalledWith('Chip'));

        pluginState.describe = () => description;
        view.rerender(previewElement(configOf('Checkbox'), { designSystem: unloaded, onLoadComponent }));
        await waitFor(() => expect(lastWebPayload()?.component.id).toBe('Checkbox'));
        finishLoad();

        await waitFor(() => expect(pluginState.webAssemblies.at(-1)?.config.getName()).toBe('Checkbox'));
        expect(pluginState.webAssemblies.at(-1)?.describedRelated).toBeUndefined();
        expect(screen.queryByTestId('preview-unavailable')).not.toBeInTheDocument();
    });

    it('does not load the web plugin manifest for a Compose component', async () => {
        pluginState.webUrl = undefined;
        render(previewElement(configOf('BasicButton', 'compose')));

        await Promise.resolve();
        expect(pluginState.fetchDescriptor).not.toHaveBeenCalled();
        expect(pluginState.loadManifest).not.toHaveBeenCalled();
        expect(screen.queryByTestId('web-frame')).not.toBeInTheDocument();
    });
});
