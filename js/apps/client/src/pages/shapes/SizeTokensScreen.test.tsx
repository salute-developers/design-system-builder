import { act, cleanup, fireEvent, render, renderHook, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Outlet, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { notifyEditorDataInvalidated } from '../../api/draftInvalidationStream';
import type { DesignSystem, Theme } from '../../controllers';
import { getDraftAutosaveStatus } from '../../api/draftAutosaveActivity';
import {
    createHttpSizeTokenRepository,
    setSizeTokenRepository,
    SizeTokenOperationError,
    themeValuesFromToken,
    toRem,
    type DimensionToken,
    type ShadowLayer,
    type ShadowToken,
    type SizeToken,
    type SizeTokenCommand,
    type SizeTokenContext,
    type SizeTokenRepository,
    type SizeTokenResult,
    type SizeTokens,
} from '../../modules/sizeTokens';
import type { ThemePalette } from '../../modules/palette';
import { SizeTokensScreen } from './SizeTokensScreen';
import { Shapes } from './Shapes';

const describeToken = vi.hoisted(() => vi.fn(async () => undefined));
vi.mock('../../modules/sizeTokens/data/tokenDescription', () => ({ saveSizeTokenDescription: describeToken }));
const saveEnabled = vi.hoisted(() => vi.fn(async () => undefined));
vi.mock('../../api/tokenEnabled', () => ({ saveTokenEnabled: saveEnabled }));

const tokenReset = vi.hoisted(() => ({
    reset: vi.fn(), busy: false, error: null as string | null, refreshFailed: false, retryRefresh: vi.fn(),
    onDone: undefined as ((...args: Parameters<NonNullable<MountOptions['refreshChanges']>>) => Promise<void>) | undefined,
}));
const undoRepository = vi.hoisted(() => ({ listTokenTargets: vi.fn(), revertAction: vi.fn() }));
vi.mock('../../api/versionJournalRepository', () => ({ versionJournalRepository: undoRepository }));
vi.mock('../../features/versionJournal/tokenReset', () => ({
    useTokenReset: (_context: unknown, onDone: NonNullable<MountOptions['refreshChanges']>) => {
        tokenReset.onDone = onDone;
        return tokenReset;
    },
}));
beforeEach(() => {
    tokenReset.refreshFailed = false;
    tokenReset.error = null;
    undoRepository.listTokenTargets.mockReset().mockResolvedValue({
        draftId: 'draft', targets: ['first', 'second'].map((id) => ({
            entityType: 'token-value', entityId: id, operation: 'updated', expectedRevision: 1,
            actionId: `g_${id}`, actionFingerprint: `${id}/1`,
        })),
    });
    undoRepository.revertAction.mockReset().mockResolvedValueOnce(undefined).mockRejectedValueOnce(new Error('response lost'));
});
vi.mock('../../api/tokenRepository', () => ({
    tokenRepository: {
        async listDefinitions() {
            return [
                { id: 'id-round.l', name: 'round.l' },
                { id: 'id-down.hard.m', name: 'down.hard.m' },
                { id: 'id-text.default.primary', name: 'text.default.primary' },
            ];
        },
    },
}));

const dimension = (
    kind: 'radius' | 'spacing',
    name: string,
    valuePx: number | null,
    extra: Partial<DimensionToken> = {},
): DimensionToken => ({
    kind,
    tokenId: `id-${name}`,
    name,
    valuePx,
    fullRounding: name === 'round.circle',
    platforms: {},
    native: { ios: valuePx, android: valuePx },
    platformsDiffer: false,
    components: [],
    derived: [],
    ...extra,
});

const layer = (offsetY: number, blur: number, color = '#00000014'): ShadowLayer => ({
    offsetX: 0,
    offsetY,
    blur,
    spread: -4,
    color,
});

const shadow = (name: string, layers: ShadowLayer[], extra: Partial<ShadowToken> = {}): ShadowToken => ({
    kind: 'shadow',
    tokenId: `id-${name}`,
    name,
    layers,
    fallbackElevation: 4,
    platforms: {},
    native: { ios: { layers }, android: { layers } },
    platformsDiffer: false,
    components: [],
    ...extra,
});

const fixture = (): SizeToken[] => [
    dimension('radius', 'round.m', 12, {
        components: [
            { name: 'Slider', count: 2 },
            { name: 'EmptyState', count: 3 },
        ],
    }),
    dimension('radius', 'round.l', 16, {
        derived: [
            {
                offsetPx: -2,
                valuePx: 14,
                usages: [
                    { component: 'Button', platform: 'web', parameter: 'buttonRadius' },
                    { component: 'IconButton', platform: 'web', parameter: 'iconButtonRadius' },
                ],
            },
        ],
    }),
    dimension('radius', 'round.xxl', 32, { native: { ios: 40, android: 40 }, platformsDiffer: true }),
    dimension('radius', 'round.circle', null),
    dimension('spacing', 'spacing.4x', 8),
    dimension('spacing', 'spacing.2x', 4),
    shadow('down.soft.s', [layer(4, 14), layer(1, 4)], { fallbackElevation: 2 }),
    shadow('down.soft.m', [layer(8, 24)]),
    shadow('down.hard.m', [layer(6, 12, '#00000029')], {
        components: [
            { name: 'Popover', count: 1 },
            { name: 'Select', count: 2 },
        ],
    }),
    shadow('up.soft.m', [layer(-8, 24)], { fallbackElevation: 0 }),
    shadow('up.hard.m', [layer(-6, 12)], { fallbackElevation: 0, components: [{ name: 'Select', count: 1 }] }),
];

interface UpdateBody {
    valuePx?: number;
    layers?: ShadowLayer[];
    fallbackElevation?: number;
    platforms: Partial<Record<'ios' | 'android', number | { layers: ShadowLayer[] }>>;
    writePlatforms?: Array<'web' | 'ios' | 'android'>;
    preserveAndroidLayers?: boolean;
}

/** Палитра темы с одной растяжкой: Gray 900 — `#1A1A1A`. */
const PALETTE: ThemePalette = {
    tenantId: 'tenant',
    editRevision: 0,
    canEdit: true,
    offBrand: false,
    groups: [{ id: 'neutral', kind: 'system', systemKey: 'neutral', label: 'Neutral', ramps: [] }],
    tokens: [],
    template: [{ type: 'general', shade: 'gray', steps: [{ step: 900, value: '#1A1A1A' }] }],
};

/** Ссылка цвета слоя раскрывается в HEX ступени, как в ответе `ds-service`: `color` и `colorRef`. */
const resolveLayer = (layer: ShadowLayer): ShadowLayer => {
    const match = /^\[general\.gray\.900\](?:\[([\d.]+)\])?$/.exec(layer.color);
    if (!match) return layer;
    const alpha = Math.round(Number(match[1] ?? 1) * 255)
        .toString(16)
        .padStart(2, '0')
        .toUpperCase();
    return { ...layer, color: `#1A1A1A${alpha}`, colorRef: layer.color };
};

/** Ответ изменения по телу команды: токен в формате чтения с новым значением. */
const applyBody = (token: SizeToken, body: UpdateBody): SizeToken => {
    const written = body.writePlatforms ?? ['web', 'ios', 'android'];
    if (token.kind === 'shadow') {
        const own = (platform: 'ios' | 'android') =>
            (body.platforms[platform] as { layers: ShadowLayer[] } | undefined)?.layers.map(resolveLayer);
        const layers = (body.layers ?? token.layers).map(resolveLayer);
        return {
            ...token,
            layers,
            fallbackElevation: body.fallbackElevation ?? token.fallbackElevation,
            platforms: Object.fromEntries(
                (['ios', 'android'] as const).flatMap((platform) =>
                    own(platform) ? [[platform, { layers: own(platform)! }]] : [],
                ),
            ),
            native: {
                ios: written.includes('ios') ? { layers: own('ios') ?? layers } : token.native.ios,
                android:
                    written.includes('android') && !body.preserveAndroidLayers
                        ? { layers: own('android') ?? layers }
                        : token.native.android,
            },
            platformsDiffer: false,
        };
    }
    const valuePx = body.valuePx ?? token.valuePx ?? 0;
    const platforms = body.platforms as Partial<Record<'ios' | 'android', number>>;
    return {
        ...token,
        valuePx,
        platforms,
        native: {
            ios: written.includes('ios') ? (platforms.ios ?? valuePx) : token.native.ios,
            android: written.includes('android') ? (platforms.android ?? valuePx) : token.native.android,
        },
        platformsDiffer: false,
        derived: token.derived.map((item) => ({ ...item, valuePx: Math.max(0, valuePx + item.offsetPx) })),
    };
};

let state: SizeTokens;
const http = createHttpSizeTokenRepository();
const repository = {
    load: vi.fn<SizeTokenRepository['load']>(),
    command: vi.fn<SizeTokenRepository['command']>((context, operation) => http.command(context, operation)),
    send: vi.fn<(context: SizeTokenContext, command: SizeTokenCommand) => Promise<SizeTokenResult>>(),
};
const sent = (operation: SizeTokenCommand['operation']) =>
    repository.send.mock.calls.map(([, command]) => command).filter((command) => command.operation === operation);
const updates = () => sent('update').map((command) => command.body as UpdateBody);

const respond = async (_: SizeTokenContext, command: SizeTokenCommand): Promise<SizeTokenResult> => {
    if (command.operation === 'update') {
        const token = applyBody(
            state.tokens.find((item) => item.tokenId === command.tokenId)!,
            command.body as UpdateBody,
        );
        state = { ...state, tokens: state.tokens.map((item) => (item.tokenId === token.tokenId ? token : item)) };
        // Как `ds-service`: в записанных значениях цвет слоя — исходная ссылка на палитру, раскрытый HEX — в `token`.
        const stored = (layers: ShadowLayer[]) =>
            layers.map((layer) => ({ ...layer, color: layer.colorRef ?? layer.color }));
        const values = themeValuesFromToken(
            token.kind === 'shadow'
                ? {
                      ...token,
                      layers: stored(token.layers),
                      platforms: Object.fromEntries(
                          Object.entries(token.platforms).map(([platform, item]) => [
                              platform,
                              item && { layers: stored(item.layers) },
                          ]),
                      ),
                  }
                : token,
        )!;
        return {
            type: 'update',
            token,
            values: (['web', 'ios', 'android'] as const).map((platform) => ({
                platform,
                value: ([] as unknown[]).concat(values[platform]),
                overridden: platform !== 'web' && token.platforms[platform] !== undefined,
            })),
        };
    }
    if (command.operation === 'delete') return { type: 'delete', deletedTokenIds: [command.tokenId!] };
    if (command.operation === 'rename') {
        const current = state.tokens.find((item) => item.tokenId === command.tokenId)!;
        const { name } = command.body as { name: string };
        const token = { ...current, name: current.kind === 'shadow' ? name : current.name.replace(/[^.]+$/, name) };
        state = { ...state, tokens: state.tokens.map((item) => (item.tokenId === token.tokenId ? token : item)) };
        return { type: 'rename', token };
    }
    const request = command.body as
        | { kind: 'radius' | 'spacing'; name: string; valuePx: number }
        | { kind: 'shadow'; name: string; layers: ShadowLayer[] };
    const created =
        request.kind === 'shadow'
            ? [shadow(request.name, request.layers)]
            : [
                  dimension(
                      request.kind,
                      `${request.kind === 'radius' ? 'round' : 'spacing'}.${request.name}`,
                      request.valuePx,
                  ),
              ];
    state = { ...state, tokens: [...state.tokens, ...created] };
    return { type: 'create', created };
};

/** Отключённые токены модели темы на время теста. */
let disabledSizeTokens: string[] = [];

/** Модель темы: значения платформ по имени токена. */
const themeModel = () => {
    const values = new Map<string, Record<string, unknown>>();
    const descriptions = new Map<string, string | undefined>([['round.m', 'Базовый радиус компонентов.']]);
    const disabled = new Set<string>(disabledSizeTokens);
    const token = (name: string) => ({
        setValue: (platform: string, value: unknown) =>
            values.set(name, { ...(values.get(name) ?? {}), [platform]: value }),
        getValue: (platform: string) => values.get(name)?.[platform],
        getDescription: () => descriptions.get(name),
        setDescription: (value?: string) => descriptions.set(name, value),
        getEnabled: () => !disabled.has(name),
        setEnabled: (value: boolean) => (value ? disabled.delete(name) : disabled.add(name)),
    });
    const theme = {
        getName: () => 'base_default',
        getToken: (name: string) => (values.has(name) ? token(name) : undefined),
        addToken: (_: string, added: { getName: () => string }) => values.set(added.getName(), {}),
        removeToken: (name: string) => values.delete(name),
    };
    state.tokens.forEach((item) => values.set(item.name, {}));
    return { theme: theme as unknown as Theme, values };
};

const LocationProbe = () => <output data-testid="location">{useLocation().search}</output>;

let tenantSeq = 0;

interface MountOptions {
    viaOutlet?: boolean;
    refreshChanges?: (changes: unknown[], options?: unknown) => Promise<void>;
    tenantId?: string;
    palette?: ThemePalette | null;
    role?: string;
    readOnly?: boolean;
    versionId?: string;
    route?: string;
    changedTokenNames?: Set<string>;
}

const renderScreen = async ({
    tenantId = `tenant-${++tenantSeq}`,
    role = 'maintainer',
    readOnly = false,
    versionId,
    route = '/',
    palette = null,
    changedTokenNames,
    viaOutlet = false,
    refreshChanges,
}: MountOptions = {}) => {
    // Отдельная тема на каждый тест: сессии автосохранения хранятся по контексту темы.
    const context = { projectId: 'project-1', designSystemId: 'ds-1', tenantId, versionId };
    const parameters = { readOnly, effectiveRole: role };
    const designSystem = { getName: () => 'System', getParameters: () => parameters } as unknown as DesignSystem;
    const model = themeModel();
    const rerender = vi.fn();
    const view = (theme: Theme) => (
        <MemoryRouter initialEntries={[viaOutlet ? `/projects/project-1/design-systems/ds-1/themes/${tenantId}` : route]}>
            {viaOutlet ? (
                <Routes><Route path="/projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                    element={<Outlet context={{ designSystem, theme, palette, rerender, changedTokenNames,
                        refreshChanges, reload: vi.fn() }} />}>
                    <Route index element={<Shapes />} />
                </Route></Routes>
            ) : <SizeTokensScreen
                context={context}
                designSystem={designSystem}
                theme={theme}
                palette={palette}
                rerender={rerender}
                changedTokenNames={changedTokenNames}
                refreshChanges={refreshChanges}
            />}
            <LocationProbe />
        </MemoryRouter>
    );
    const result = render(view(model.theme));
    await screen.findByTestId('size-tokens-screen');
    /** Новая модель темы — как после сигнала об изменении черновика в другом месте. */
    const replaceTheme = () => {
        notifyEditorDataInvalidated(context, new Set(['theme-tokens']));
        result.rerender(view(themeModel().theme));
    };
    return {
        context,
        values: model.values,
        rerender,
        replaceTheme,
        unmount: result.unmount,
        remount: () => render(view(themeModel().theme)),
    };
};

const inspector = () => document.querySelector('.properties-panel') as HTMLElement;
/** Заголовок шапки инспектора — имя токена. */
const title = () => inspector().querySelector('.tw-inspector-title') as HTMLElement | null;
const tree = () => document.querySelector('.token-browser') as HTMLElement;
const board = () => document.querySelector('.preview-canvas') as HTMLElement;
const row = (name: string) => tree().querySelector(`[data-token-name="${name}"]`) as HTMLElement;
const commit = (field: HTMLElement, value: string) => {
    fireEvent.change(field, { target: { value } });
    fireEvent.blur(field);
};
const valueField = () => within(inspector()).getByRole('textbox', { name: 'Значение, px' });
const saveStatus = () => screen.getByTestId('size-tokens-save-status');
/** Выбирает платформу предпросмотра в меню над бордом. */
const choosePlatform = (label: 'Web' | 'iOS' | 'Android') => {
    fireEvent.click(screen.getByRole('button', { name: /^Платформа: / }));
    fireEvent.click(
        within(screen.getByRole('menu', { name: 'Платформа' })).getByRole('menuitemradio', { name: label }),
    );
};

beforeEach(() => {
    localStorage.clear();
    state = { canEdit: true, tokens: fixture() };
    repository.load.mockReset().mockImplementation(async () => structuredClone(state));
    repository.command.mockClear();
    repository.send.mockReset().mockImplementation(respond);
    setSizeTokenRepository(repository);
});

afterEach(() => {
    cleanup();
    vi.useRealTimers();
});

describe('SizeTokensScreen', () => {
    it('awaits the real outlet metadata refresh and retries it without another undo', async () => {
        const refreshChanges = vi.fn().mockRejectedValueOnce(new Error('metadata offline')).mockResolvedValue(undefined);
        const { context: readContext } = await renderScreen({ viaOutlet: true, refreshChanges,
            changedTokenNames: new Set(['round.m']) });
        const reads = repository.load.mock.calls.length;
        const actual = await vi.importActual<typeof import('../../features/versionJournal/tokenReset')>('../../features/versionJournal/tokenReset');
        const { result } = renderHook(() => actual.useTokenReset(readContext, async (...args) => tokenReset.onDone!(...args)));
        await act(() => result.current.reset(new Set(['id-round.m'])));
        expect(refreshChanges).toHaveBeenCalledWith(expect.any(Array), { outcome: 'unknown' });
        expect(result.current.refreshFailed).toBe(true);
        expect(result.current.error).toContain('частично');
        await act(() => result.current.retryRefresh());
        expect(result.current.refreshFailed).toBe(false);
        expect(repository.load.mock.calls.length).toBeGreaterThan(reads);
        expect(refreshChanges).toHaveBeenCalledTimes(2);
        expect(undoRepository.revertAction).toHaveBeenCalledTimes(2);
        expect(screen.getByTestId('size-tokens-screen')).toBeInTheDocument();
    });

    it('keeps reset pending when the real size reload callback fails and retries only the read', async () => {
        const { context: readContext } = await renderScreen({ changedTokenNames: new Set(['round.m']) });
        repository.load.mockRejectedValueOnce(new Error('offline'));
        const actual = await vi.importActual<typeof import('../../features/versionJournal/tokenReset')>('../../features/versionJournal/tokenReset');
        expect(tokenReset.onDone).toBeTypeOf('function');
        const { result } = renderHook(() => actual.useTokenReset(readContext, async (...args) => tokenReset.onDone!(...args)));
        await act(() => result.current.reset(new Set(['id-round.m'])));
        expect(result.current.refreshFailed).toBe(true);
        expect(result.current.error).toContain('частично');
        await act(() => result.current.retryRefresh());
        expect(result.current.refreshFailed).toBe(false);
        expect(result.current.error).toContain('частично');
        expect(undoRepository.revertAction).toHaveBeenCalledTimes(2);
    });

    it('keeps the explicit partial reset warning visible after successful reconciliation', async () => {
        tokenReset.error = 'Изменения могли отмениться частично. Проверьте актуальные значения.';
        tokenReset.refreshFailed = false;
        await renderScreen({ changedTokenNames: new Set(['round.m']) });
        expect(screen.getByRole('alert')).toHaveTextContent('Изменения могли отмениться частично');
        expect(screen.queryByRole('button', { name: 'Повторить загрузку данных' })).not.toBeInTheDocument();
        expect(within(inspector()).getByRole('button', { name: 'Сбросить изменения токена' })).not.toBeDisabled();
    });

    it('blocks another reset and offers a read retry while reconciliation is pending', async () => {
        tokenReset.refreshFailed = true;
        tokenReset.error = 'Изменения могли отмениться частично.';
        await renderScreen({ changedTokenNames: new Set(['round.m']) });
        expect(within(inspector()).getByRole('button', { name: 'Сбросить изменения токена' })).toBeDisabled();
        fireEvent.click(screen.getByRole('button', { name: 'Повторить загрузку данных' }));
        expect(tokenReset.retryRefresh).toHaveBeenCalledTimes(1);
    });

    it('показывает дерево разделов, борд радиусов и инспектор round.m по умолчанию', async () => {
        await renderScreen();
        const headings = within(tree()).getAllByRole('button', { expanded: true });
        expect(headings.map((item) => item.lastChild?.textContent)).toEqual(['Радиусы', 'Отступы', 'Тени']);
        expect(row('round.m')).toHaveTextContent('M12 px');
        expect(row('round.circle')).toHaveTextContent('CircleFull');
        expect(row('spacing.4x')).toHaveTextContent('4x8 px');
        expect(row('down.soft.s')).toHaveTextContent('Down Soft SY 4 · B 14 · 2 сл.');
        expect(title()).toHaveTextContent('round.m');
        expect(valueField()).toHaveValue('12');
        expect(row('round.m')).toHaveClass('is-selected');
        // Радиусы по значению, полное скругление последним.
        const radii = [...screen.getByTestId('size-section-radius').querySelectorAll('[data-token-name]')].map((item) =>
            item.getAttribute('data-token-name'),
        );
        expect(radii).toEqual(['round.m', 'round.l', 'round.xxl', 'round.circle']);
        expect(within(inspector()).getByTestId('size-token-impact')).toHaveTextContent('ВлияниеКомпоненты2');
        expect(inspector()).toHaveTextContent('Список компонентов · 5 экземпляров');
        expect(screen.queryByTestId('size-tokens-legacy-draft')).toBeNull();
    });

    it('отмечает в дереве токены с неопубликованными изменениями', async () => {
        await renderScreen({ changedTokenNames: new Set(['round.m', 'down.soft.s']) });
        expect(within(row('round.m')).getByLabelText('Есть изменения')).toBeInTheDocument();
        expect(within(row('down.soft.s')).getByLabelText('Есть изменения')).toBeInTheDocument();
        expect(within(row('round.l')).queryByLabelText('Есть изменения')).toBeNull();
    });

    it('выбирает токен в дереве и на борде', async () => {
        await renderScreen();
        fireEvent.click(row('spacing.4x'));
        expect(title()).toHaveTextContent('spacing.4x');
        expect(valueField()).toHaveValue('8');
        fireEvent.click(row('down.soft.m'));
        fireEvent.click(within(board()).getByRole('button', { name: 'up.hard.m' }));
        expect(title()).toHaveTextContent('up.hard.m');
        expect(row('up.hard.m')).toHaveClass('is-selected');
    });

    it('ищет токены по имени и сворачивает раздел', async () => {
        await renderScreen();
        fireEvent.click(within(tree()).getByRole('button', { name: 'Поиск' }));
        fireEvent.change(within(tree()).getByRole('textbox', { name: 'Найти токен' }), { target: { value: 'HARD' } });
        expect(tree().querySelectorAll('[data-token-name]')).toHaveLength(2);
        expect(row('down.hard.m')).toBeInTheDocument();
        fireEvent.change(within(tree()).getByRole('textbox', { name: 'Найти токен' }), { target: { value: '' } });
        fireEvent.click(within(tree()).getByRole('button', { name: 'Отступы' }));
        expect(row('spacing.4x')).toBeNull();
        expect(within(tree()).getByRole('button', { name: 'Отступы' })).toHaveAttribute('aria-expanded', 'false');
        fireEvent.click(within(tree()).getByRole('button', { name: 'Отступы' }));
        expect(row('spacing.4x')).toBeInTheDocument();
    });

    it('открывает токен по ?tokenId, раскрывает его раздел и заменяет адрес при выборе', async () => {
        localStorage.setItem('ds_size_tokens_collapsed', JSON.stringify({ shadow: true }));
        await renderScreen({ route: '/?tokenId=id-down.hard.m&versionId=v1' });
        await waitFor(() => expect(title()).toHaveTextContent('down.hard.m'));
        expect(row('down.hard.m')).toHaveClass('is-selected');
        fireEvent.click(row('round.l'));
        await waitFor(() => expect(screen.getByTestId('location')).toHaveTextContent('tokenId=id-round.l'));
        expect(screen.getByTestId('location')).toHaveTextContent('versionId=v1');
    });

    it('показывает «Точный источник токена недоступен» и не выбирает другой токен', async () => {
        await renderScreen({ route: '/?tokenId=id-text.default.primary' });
        await waitFor(() =>
            expect(screen.getByTestId('size-tokens-unavailable')).toHaveTextContent(
                'Точный источник токена недоступен.',
            ),
        );
        expect(title()).toBeNull();
        expect(tree().querySelector('.is-selected')).toBeNull();
    });

    it('сохраняет правку одной операцией с базовыми редакциями и обновляет модель темы', async () => {
        const { values, context, rerender } = await renderScreen();
        commit(valueField(), '13');
        commit(valueField(), '14');
        expect(saveStatus()).toHaveTextContent('Сохранение…');
        expect(getDraftAutosaveStatus(context)).toBe('pending');
        await waitFor(() => expect(saveStatus()).toHaveTextContent('Сохранено'));
        expect(updates()).toEqual([
            { valuePx: 14, platforms: {}, writePlatforms: ['web'], baseRevisions: { web: 0, ios: 0, android: 0 } },
        ]);
        expect(sent('update')[0].path).toBe(
            `/api/projects/project-1/design-systems/ds-1/tenants/${context.tenantId}/size-tokens/id-round.m/value`,
        );
        expect(getDraftAutosaveStatus(context)).toBe('saved');
        expect(values.get('round.m')?.web).toBe(toRem(14));
        expect(rerender).toHaveBeenCalled();
        expect(row('round.m')).toHaveTextContent('14 px');
    });

    it('платформы правятся независимо, а Все платформы заменяет разные значения', async () => {
        await renderScreen();
        fireEvent.click(row('round.l'));
        choosePlatform('Android');
        // Без своего значения Android поле показывает веб и правится без «+»: правка становится значением Android.
        expect(valueField()).toHaveValue('16');
        expect(valueField()).toBeEnabled();
        expect(within(inspector()).queryByRole('button', { name: 'Своё значение платформы' })).toBeNull();
        commit(valueField(), '18');
        await waitFor(() => expect(updates()).toHaveLength(1));
        expect(updates()[0]).toMatchObject({ valuePx: 16, platforms: { android: 18 } });
        const android = valueField();
        expect(android).toHaveValue('18');
        expect(inspector()).not.toHaveTextContent('↳ Android');
        expect(within(inspector()).queryByRole('button', { name: 'Убрать своё значение Android' })).toBeNull();
        await waitFor(() => expect(saveStatus()).toHaveTextContent('Сохранено'));

        // Правка веба оставляет своё значение Android.
        choosePlatform('Web');
        expect(screen.queryByTestId('override-android')).toBeNull();
        commit(valueField(), '20');
        await waitFor(() => expect(updates()).toHaveLength(2));
        expect(updates()[1]).toMatchObject({ valuePx: 20, platforms: { android: 18 } });
        await waitFor(() => expect(saveStatus()).toHaveTextContent('Сохранено'));
        choosePlatform('Android');
        expect(valueField()).toHaveValue('18');

        choosePlatform('iOS');
        expect(valueField()).toHaveValue('16');
        commit(valueField(), '22');
        expect(valueField()).toHaveValue('22');
        await waitFor(() => expect(updates()).toHaveLength(3));

        choosePlatform('Android');
        fireEvent.click(within(inspector()).getByRole('tab', { name: 'Все платформы' }));
        expect(valueField()).toHaveValue('');
        expect(valueField()).toHaveAttribute('placeholder', 'Переопределено в платформе');
        commit(valueField(), '20');
        expect(valueField()).toHaveValue('20');
        await waitFor(() => expect(updates()).toHaveLength(4));
        expect(updates()[3]).toMatchObject({ valuePx: 20, platforms: {}, writePlatforms: ['web', 'ios', 'android'] });
        choosePlatform('iOS');
        expect(valueField()).toHaveValue('20');
        choosePlatform('Android');
        expect(valueField()).toHaveValue('20');
    });

    it('показывает прочитанные значения платформ без прежних предупреждений', async () => {
        await renderScreen();
        fireEvent.click(row('round.xxl'));
        expect(screen.queryByTestId('platforms-differ')).toBeNull();
        expect(valueField()).toHaveValue('32');
        choosePlatform('iOS');
        expect(valueField()).toHaveValue('40');
        choosePlatform('Android');
        expect(valueField()).toHaveValue('40');
        expect(repository.send).not.toHaveBeenCalled();
    });

    it('показывает вычисляемые радиусы на борде и в инспекторе и пересчитывает их', async () => {
        await renderScreen();
        const derived = screen.getByTestId('derived-radii');
        expect(derived).toHaveTextContent('Источник и смещение из компонентов: Button, IconButton');
        // Плитка «L − 2 14»: подпись в одну строку, компоненты — в доступном имени.
        expect(within(derived).getByRole('button', { name: 'L − 2, 14 px, Button, IconButton' })).toHaveTextContent(
            'L − 214',
        );
        fireEvent.click(within(derived).getByRole('button', { name: /L − 2/ }));
        expect(title()).toHaveTextContent('round.l');
        const section = screen.getByTestId('derived-section');
        expect(section).toHaveTextContent('Button · Web · buttonRadius; IconButton · Web · iconButtonRadius');
        expect(section).toHaveTextContent('Смещение задаётся в компоненте.');
        commit(valueField(), '20');
        expect(screen.getByTestId('derived-section')).toHaveTextContent('18 px');
        expect(
            within(screen.getByTestId('derived-radii')).getByRole('button', {
                name: 'L − 2, 18 px, Button, IconButton',
            }),
        ).toBeInTheDocument();
    });

    it('не показывает группу «Вычисляемые» без смещений', async () => {
        state = {
            ...state,
            tokens: state.tokens.map((token) => (token.kind === 'radius' ? { ...token, derived: [] } : token)),
        };
        await renderScreen();
        expect(screen.queryByTestId('derived-radii')).toBeNull();
    });

    it('показывает полное скругление недоступным', async () => {
        await renderScreen();
        fireEvent.click(row('round.circle'));
        expect(valueField()).toHaveValue('Full');
        expect(valueField()).toBeDisabled();
        expect(inspector()).toHaveTextContent('Полное скругление');
        expect(within(inspector()).queryByRole('button', { name: 'Своё значение платформы' })).toBeNull();
    });

    it('показывает ошибку значения у поля и оставляет сохранённое значение в дереве', async () => {
        await renderScreen();
        commit(valueField(), '1200');
        expect(inspector()).toHaveTextContent('Значение должно быть в диапазоне 0–1000 px.');
        expect(valueField()).toHaveValue('1200');
        commit(valueField(), '12.5');
        expect(inspector()).toHaveTextContent('Размер должен быть целым числом.');
        await act(() => new Promise((done) => setTimeout(done, 450)));
        expect(repository.send).not.toHaveBeenCalled();

        repository.send.mockRejectedValueOnce(
            new SizeTokenOperationError(
                'invalid',
                'Значение должно быть в диапазоне 0–1000 px.',
                'INVALID_SIZE_VALUE',
                'valuePx',
            ),
        );
        commit(valueField(), '999');
        await waitFor(() => expect(saveStatus()).toHaveTextContent('Не сохранено'));
        expect(within(saveStatus()).queryByRole('button', { name: 'Повторить' })).toBeNull();
        expect(inspector().querySelector('.tw-field-message')).toHaveTextContent(
            'Значение должно быть в диапазоне 0–1000 px.',
        );
        expect(valueField()).toHaveValue('999');
        expect(row('round.m')).toHaveTextContent('12 px');
    });

    it('при ошибке сети оставляет ввод, повторяет отправку и отправляет сразу по «Повторить»', async () => {
        await renderScreen();
        repository.send.mockRejectedValueOnce(new SizeTokenOperationError('network', 'Сервис недоступен'));
        commit(valueField(), '15');
        await waitFor(() => expect(saveStatus()).toHaveTextContent('Не сохранено'));
        expect(valueField()).toHaveValue('15');
        fireEvent.click(within(saveStatus()).getByRole('button', { name: 'Повторить' }));
        await waitFor(() => expect(saveStatus()).toHaveTextContent('Сохранено'));
        expect(repository.send).toHaveBeenCalledTimes(2);
        // «Повторить» отправляет ту же правку, а автоматический повтор не отправляет её ещё раз.
        await act(() => new Promise((done) => setTimeout(done, 1_100)));
        expect(repository.send).toHaveBeenCalledTimes(2);
    });

    it('reuses unchanged section data after leaving and returning', async () => {
        const { context } = await renderScreen();
        expect(repository.load).toHaveBeenCalledOnce();
        await act(async () => cleanup());
        await renderScreen({ tenantId: context.tenantId });
        expect(repository.load).toHaveBeenCalledOnce();
    });

    it('перечитывает раздел по новой модели темы только после отправки очереди', async () => {
        const { replaceTheme } = await renderScreen();
        expect(repository.load).toHaveBeenCalledTimes(1);
        let finish: (result: SizeTokenResult) => void = () => undefined;
        repository.send.mockImplementationOnce((context, command) =>
            new Promise((resolve) => (finish = resolve)).then(() => respond(context, command)),
        );
        commit(valueField(), '15');
        state = {
            ...state,
            tokens: state.tokens.map((token) => (token.name === 'spacing.4x' ? { ...token, valuePx: 10 } : token)),
        };
        replaceTheme();
        await act(() => new Promise((done) => setTimeout(done, 450)));
        expect(repository.load).toHaveBeenCalledTimes(1);
        // Локальный ввод не заменяется.
        expect(valueField()).toHaveValue('15');
        await act(async () => finish(undefined as never));
        await waitFor(() => expect(repository.load).toHaveBeenCalledTimes(2));
        await waitFor(() => expect(row('spacing.4x')).toHaveTextContent('10 px'));
        expect(row('round.m')).toHaveTextContent('15 px');
    });

    it('правит слои платформ независимо и применяет общий параметр без сброса остальных', async () => {
        await renderScreen();
        fireEvent.click(row('down.hard.m'));
        expect(title()).toHaveTextContent('down.hard.m');
        expect(within(inspector()).queryByRole('button', { name: 'Удалить слой 1' })).toBeNull();
        const input = (name: string) => within(inspector()).getByRole('textbox', { name });
        commit(input('Web, слой 1, Y'), '10');
        await waitFor(() => expect(updates()).toHaveLength(1));
        expect(updates()[0]).toMatchObject({
            layers: [{ ...layer(6, 12, '#00000029'), offsetY: 10 }],
            fallbackElevation: 4,
            platforms: {},
            writePlatforms: ['web'],
        });
        commit(input('Web, слой 1, HEX'), '#000000');
        commit(input('Web, слой 1, прозрачность'), '24%');
        await waitFor(() => expect(updates()).toHaveLength(2));
        expect(updates()[1].layers?.[0].color).toBe('#0000003D');
        commit(input('Web, слой 1, Blur'), '-1');
        expect(inspector()).toHaveTextContent('Blur: Значение должно быть в диапазоне 0–200 px.');

        choosePlatform('iOS');
        expect(input('iOS, слой 1, Y')).toHaveValue('6');
        commit(input('iOS, слой 1, X'), '3');
        await waitFor(() => expect(updates()).toHaveLength(3));
        const ios = updates()[2].platforms.ios as { layers: ShadowLayer[] };
        expect(ios.layers[0].offsetX).toBe(3);
        expect(updates()[2].layers?.[0].offsetX).toBe(0);
        expect(updates()[2]).toMatchObject({ writePlatforms: ['ios'] });
        expect(inspector()).not.toHaveTextContent('↳ iOS');
        expect(within(inspector()).queryByRole('button', { name: 'Убрать свои слои iOS' })).toBeNull();

        choosePlatform('Web');
        fireEvent.click(within(inspector()).getByRole('button', { name: '+ Добавить слой' }));
        await waitFor(() => expect(updates()).toHaveLength(4));
        expect(updates()[3].layers).toHaveLength(2);
        choosePlatform('Android');
        commit(input('Запасная высота Android'), '6');
        await waitFor(() => expect(updates()).toHaveLength(5));
        expect(updates()[4].fallbackElevation).toBe(6);
        expect(updates()[4].layers).toHaveLength(2);

        fireEvent.click(within(inspector()).getByRole('tab', { name: 'Все платформы' }));
        commit(input('Все платформы, слой 1, X'), '2');
        await waitFor(() => expect(updates()).toHaveLength(6));
        expect(updates()[5].layers?.[0].offsetX).toBe(2);
        const nextIos = updates()[5].platforms.ios as { layers: ShadowLayer[] };
        expect(nextIos.layers[0].offsetX).toBe(2);
        expect(nextIos.layers[0].offsetY).toBe(6);
        expect(updates()[5].layers?.[0].offsetY).toBe(10);
    });

    it.each([true, false])(
        'накопление Elevation и Web Blur сохраняет Android layers, elevationFirst=%s',
        async (elevationFirst) => {
            await renderScreen();
            fireEvent.click(row('down.hard.m'));
            const blur = () => {
                choosePlatform('Web');
                commit(within(inspector()).getByRole('textbox', { name: 'Web, слой 1, Blur' }), '16');
            };
            const elevation = () => {
                choosePlatform('Android');
                commit(within(inspector()).getByRole('textbox', { name: 'Запасная высота Android' }), '6');
            };
            if (elevationFirst) {
                elevation();
                blur();
            } else {
                blur();
                elevation();
            }
            await waitFor(() => expect(updates()).toHaveLength(1));
            expect(updates()[0]).toMatchObject({ preserveAndroidLayers: true, fallbackElevation: 6 });
            expect(updates()[0].layers?.[0].blur).toBe(16);
            choosePlatform('Android');
            expect(within(inspector()).getByRole('textbox', { name: 'Android, слой 1, Blur' })).toHaveValue('12');
        },
    );

    it('явная правка слоя Android не теряется при последующих Web и Elevation', async () => {
        await renderScreen();
        fireEvent.click(row('down.hard.m'));
        choosePlatform('Android');
        commit(within(inspector()).getByRole('textbox', { name: 'Android, слой 1, Blur' }), '20');
        choosePlatform('Web');
        commit(within(inspector()).getByRole('textbox', { name: 'Web, слой 1, Blur' }), '16');
        choosePlatform('Android');
        commit(within(inspector()).getByRole('textbox', { name: 'Запасная высота Android' }), '6');
        await waitFor(() => expect(updates()).toHaveLength(1));
        expect(updates()[0].preserveAndroidLayers).not.toBe(true);
        const android = updates()[0].platforms.android as { layers: ShadowLayer[] };
        expect(android.layers[0].blur).toBe(20);
        expect(updates()[0].layers?.[0].blur).toBe(16);
    });

    it('выбирает цвет слоя из палитры ссылкой на ступень и заменяет ссылку HEX-цветом', async () => {
        const { values } = await renderScreen({ palette: PALETTE });
        fireEvent.click(row('down.hard.m'));
        fireEvent.click(within(inspector()).getByRole('button', { name: 'Web, слой 1, выбор цвета' }));
        const picker = screen.getByRole('dialog', { name: 'Color picker: down.hard.m, слой 1' });
        fireEvent.click(within(picker).getByRole('button', { name: 'Библиотека' }));
        fireEvent.click(within(picker).getByRole('button', { name: 'Gray 900 #1A1A1A' }));
        // Прозрачность слоя (16 %) сохраняется в ссылке.
        expect(within(inspector()).getByRole('textbox', { name: 'Web, слой 1, HEX' })).toHaveValue('Gray 900');
        expect(within(inspector()).getByRole('textbox', { name: 'Web, слой 1, прозрачность' })).toHaveValue('16');
        await waitFor(() => expect(updates()).toHaveLength(1));
        expect(updates()[0].layers?.[0].color).toBe('[general.gray.900][0.16]');
        await waitFor(() => expect(saveStatus()).toHaveTextContent('Сохранено'));
        // Модель темы для других разделов получает раскрытый цвет: ссылка невалидна в CSS `box-shadow`.
        expect(JSON.stringify(values.get('down.hard.m'))).not.toContain('[general');
        expect(JSON.stringify(values.get('down.hard.m')?.web)).toContain('#1A1A1A29');
        expect(within(inspector()).getByRole('textbox', { name: 'Web, слой 1, HEX' })).toHaveValue('Gray 900');
        expect(
            within(inspector())
                .getByRole('button', { name: 'Web, слой 1, выбор цвета' })
                .style.getPropertyValue('--swatch-color'),
        ).toBe('#1A1A1A29');

        commit(within(inspector()).getByRole('textbox', { name: 'Web, слой 1, прозрачность' }), '24');
        await waitFor(() => expect(updates()).toHaveLength(2));
        expect(updates()[1].layers?.[0].color).toBe('[general.gray.900][0.24]');

        commit(within(inspector()).getByRole('textbox', { name: 'Web, слой 1, HEX' }), '000000');
        await waitFor(() => expect(updates()).toHaveLength(3));
        expect(updates()[2].layers?.[0].color).toBe('#0000003D');
        expect(within(inspector()).getByRole('textbox', { name: 'Web, слой 1, HEX' })).toHaveValue('000000');
    });

    it('создаёт радиус, отступ и одну тень строкой внизу раздела, как в «Цветах»', async () => {
        await renderScreen();
        // «+» раздела — в действиях строки заголовка: правила показывают их при наведении и фокусе на эту строку.
        const add = within(tree()).getByRole('button', { name: 'Добавить токен в Радиусы' });
        const headingRow = add.closest('.tw-tree-row');
        expect(headingRow).toHaveClass('token-tree-heading-row');
        expect(add.parentElement).toHaveClass('tw-tree-row-actions');
        expect(headingRow).toContainElement(within(tree()).getByRole('button', { name: 'Радиусы' }));
        fireEvent.click(add);
        expect(screen.queryByRole('dialog')).toBeNull();
        const section = screen.getByTestId('size-section-radius');
        let input = within(section).getByRole('textbox', { name: 'Имя нового токена' });
        // Строка нового токена — последняя в разделе.
        expect(section.lastElementChild).toContainElement(input);
        fireEvent.change(input, { target: { value: 'M' } });
        fireEvent.keyDown(input, { key: 'Enter' });
        expect(section).toHaveTextContent('Токен round.m уже есть в теме.');
        expect(sent('create')).toHaveLength(0);
        fireEvent.change(input, { target: { value: 'XXXL' } });
        fireEvent.keyDown(input, { key: 'Enter' });
        await waitFor(() => expect(within(section).queryByRole('textbox', { name: 'Имя нового токена' })).toBeNull());
        // Значение по умолчанию — самый крупный радиус шкалы; правится потом в инспекторе.
        expect(sent('create')[0]).toMatchObject({
            method: 'POST',
            body: { kind: 'radius', name: 'xxxl', valuePx: 32 },
            idempotencyKey: expect.any(String),
        });
        expect(title()).toHaveTextContent('round.xxxl');
        expect(row('round.xxxl')).toHaveClass('is-selected');

        // Имя отступа по правилу темы задаёт значение: 14x → 28 px; другое имя — самый крупный отступ.
        fireEvent.click(within(tree()).getByRole('button', { name: 'Добавить токен в Отступы' }));
        input = within(screen.getByTestId('size-section-spacing')).getByRole('textbox', { name: 'Имя нового токена' });
        fireEvent.change(input, { target: { value: '14x' } });
        fireEvent.keyDown(input, { key: 'Enter' });
        await waitFor(() => expect(sent('create')).toHaveLength(2));
        expect(sent('create')[1].body).toEqual({ kind: 'spacing', name: '14x', valuePx: 28 });
        fireEvent.click(within(tree()).getByRole('button', { name: 'Добавить токен в Отступы' }));
        input = within(screen.getByTestId('size-section-spacing')).getByRole('textbox', { name: 'Имя нового токена' });
        fireEvent.change(input, { target: { value: 'wide' } });
        fireEvent.keyDown(input, { key: 'Enter' });
        await waitFor(() => expect(sent('create')).toHaveLength(3));
        expect(sent('create')[2].body).toEqual({ kind: 'spacing', name: 'wide', valuePx: 28 });

        // У теней «+» сначала спрашивает направление и жёсткость: создаётся одна тень этого варианта.
        // Тень — с произвольным именем: «+» сразу открывает строку имени, создаётся один токен `card`.
        fireEvent.click(within(tree()).getByRole('button', { name: 'Добавить токен в Тени' }));
        expect(within(tree()).queryByRole('menu')).toBeNull();
        input = within(screen.getByTestId('size-section-shadow')).getByRole('textbox', { name: 'Имя нового токена' });
        expect(input).toHaveAttribute('placeholder', 'Имя тени, например card или elevated.focus');
        fireEvent.change(input, { target: { value: 'card' } });
        fireEvent.keyDown(input, { key: 'Enter' });
        await waitFor(() => expect(sent('create')).toHaveLength(4));
        expect(sent('create')[3].body).toEqual({
            kind: 'shadow',
            name: 'card',
            layers: [{ offsetX: 0, offsetY: 2, blur: 4, spread: 0, color: '#0000001F' }],
            fallbackElevation: 0,
        });
        await waitFor(() => expect(row('card')).toHaveClass('is-selected'));
        expect(board().querySelector('[aria-label="card"]')).not.toBeNull();
    });

    it('закрывает строку нового токена по Escape без запроса', async () => {
        await renderScreen();
        fireEvent.click(within(tree()).getByRole('button', { name: 'Добавить токен в Радиусы' }));
        const input = within(tree()).getByRole('textbox', { name: 'Имя нового токена' });
        fireEvent.change(input, { target: { value: 'xxxl' } });
        fireEvent.keyDown(input, { key: 'Escape' });
        expect(within(tree()).queryByRole('textbox', { name: 'Имя нового токена' })).toBeNull();
        expect(sent('create')).toHaveLength(0);
    });

    it('оставляет строку открытой с текстом отказа сервера', async () => {
        await renderScreen();
        let finish: (error: Error) => void = () => undefined;
        repository.send.mockImplementationOnce(() => new Promise((_, reject) => (finish = reject)));
        fireEvent.click(within(tree()).getByRole('button', { name: 'Добавить токен в Радиусы' }));
        const input = within(tree()).getByRole('textbox', { name: 'Имя нового токена' });
        fireEvent.change(input, { target: { value: 'xxxl' } });
        fireEvent.keyDown(input, { key: 'Enter' });
        await waitFor(() => expect(input).toBeDisabled());
        await act(async () => finish(new SizeTokenOperationError('invalid', 'conflict', 'TOKEN_NAME_CONFLICT')));
        expect(screen.getByTestId('size-section-radius')).toHaveTextContent('Токен round.xxxl уже есть в теме.');
        expect(input).toHaveValue('xxxl');
        expect(input).toBeEnabled();
    });

    it('повторяет создание после сбоя сети тем же ключом и телом', async () => {
        await renderScreen();
        repository.send.mockRejectedValueOnce(new SizeTokenOperationError('network', 'Сервис недоступен'));
        fireEvent.click(within(tree()).getByRole('button', { name: 'Добавить токен в Радиусы' }));
        const input = within(tree()).getByRole('textbox', { name: 'Имя нового токена' });
        fireEvent.change(input, { target: { value: 'xxxl' } });
        fireEvent.keyDown(input, { key: 'Enter' });
        await waitFor(() => expect(within(tree()).queryByRole('textbox', { name: 'Имя нового токена' })).toBeNull(), {
            timeout: 3_000,
        });
        const [first, second] = sent('create');
        expect(second).toBe(first);
        expect(row('round.xxxl')).toBeInTheDocument();
    });

    it('удаляет используемый и неиспользуемый токен после подтверждения', async () => {
        const { values } = await renderScreen();
        commit(valueField(), '13');
        fireEvent.click(within(inspector()).getByRole('button', { name: 'Удалить токен' }));
        const dialog = screen.getByRole('dialog');
        expect(dialog).toHaveTextContent(
            'Токен удалится из черновика дизайн-системы вместе со значениями во всех темах. До публикации удаление можно отменить в журнале изменений.',
        );
        expect(dialog).toHaveTextContent(
            'Используется в компонентах: Slider, EmptyState. Ссылки компонентов на токен будут сброшены.',
        );
        expect(sent('delete')).toHaveLength(0);
        fireEvent.click(within(dialog).getByRole('button', { name: 'Удалить токен' }));
        await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
        // Сначала отправлена очередь автосохранения, затем удаление.
        expect(repository.send.mock.calls.map(([, command]) => command.operation)).toEqual(['update', 'delete']);
        expect(sent('delete')[0]).toMatchObject({ method: 'DELETE', tokenId: 'id-round.m' });
        expect(row('round.m')).toBeNull();
        expect(values.has('round.m')).toBe(false);

        fireEvent.click(row('spacing.4x'));
        fireEvent.click(within(inspector()).getByRole('button', { name: 'Удалить токен' }));
        const unused = screen.getByRole('dialog');
        expect(unused).toHaveTextContent('Токен не используется в компонентах дизайн-системы.');
        expect(sent('delete')).toHaveLength(1);
        fireEvent.click(within(unused).getByRole('button', { name: 'Удалить токен' }));
        await waitFor(() => expect(sent('delete')).toHaveLength(2));
        await waitFor(() => expect(row('spacing.4x')).toBeNull());
    });

    it('удаляет только выбранную тень: подтверждение — по её использованию', async () => {
        await renderScreen();
        repository.send.mockImplementation(async (context, command) =>
            command.operation === 'delete'
                ? { type: 'delete', deletedTokenIds: ['id-down.hard.m'] }
                : respond(context, command),
        );
        fireEvent.click(row('down.hard.m'));
        fireEvent.click(within(inspector()).getByRole('button', { name: 'Удалить токен' }));
        expect(screen.getByTestId('delete-size-token-components')).toHaveTextContent(
            'Используется в компонентах: Popover, Select. Ссылки компонентов на токен будут сброшены.',
        );
        fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Удалить токен' }));
        await waitFor(() => expect(row('down.hard.m')).toBeNull());
        // Другие варианты того же размера остаются.
        expect(row('up.soft.m')).toBeInTheDocument();
        expect(row('up.hard.m')).toBeInTheDocument();
        expect(board().querySelector('[aria-label="down.hard.m"]')).toBeNull();
    });

    it('удаляет тень, которую не используют компоненты, тоже после подтверждения', async () => {
        await renderScreen();
        fireEvent.click(row('down.soft.s'));
        fireEvent.click(within(inspector()).getByRole('button', { name: 'Удалить токен' }));
        expect(sent('delete')).toHaveLength(0);
        fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Удалить токен' }));
        await waitFor(() => expect(sent('delete')).toHaveLength(1));
    });

    it('не показывает удаление роли Editor', async () => {
        await renderScreen({ role: 'editor' });
        expect(within(inspector()).queryByRole('button', { name: 'Удалить токен' })).toBeNull();
        expect(within(tree()).getByRole('button', { name: 'Добавить токен в Радиусы' })).toBeInTheDocument();
    });

    it('в режиме просмотра показывает значения без действий и не отправляет операции', async () => {
        state = {
            ...state,
            canEdit: false,
            tokens: state.tokens.map((token) =>
                token.name === 'round.l' ? { ...token, platforms: { ios: 18 } } : token,
            ) as SizeToken[],
        };
        await renderScreen();

        expect(within(tree()).queryByRole('button', { name: /Добавить токен/ })).toBeNull();
        expect(valueField()).toBeDisabled();
        expect(within(inspector()).queryByRole('button', { name: 'Удалить токен' })).toBeNull();
        expect(within(inspector()).queryByRole('button', { name: 'Своё значение платформы' })).toBeNull();
        fireEvent.click(row('round.l'));
        // Платформу предпросмотра можно выбрать и в режиме просмотра.
        choosePlatform('iOS');
        expect(valueField()).toBeDisabled();
        expect(within(inspector()).queryByRole('button', { name: 'Убрать своё значение iOS' })).toBeNull();
        fireEvent.click(row('round.m'));
        expect(valueField()).toBeDisabled();
        expect(within(inspector()).queryByRole('button', { name: 'Своё значение платформы' })).toBeNull();
        fireEvent.click(row('round.xxl'));
        expect(within(inspector()).queryByRole('button', { name: /Оставить как свои значения/ })).toBeNull();
        fireEvent.click(row('down.soft.s'));
        expect(within(inspector()).queryByRole('button', { name: '+ Добавить слой' })).toBeNull();
        // Дерево, поиск и борд работают.
        expect(within(board()).getByRole('button', { name: 'down.soft.s' })).toHaveClass('is-selected');
        expect(repository.send).not.toHaveBeenCalled();
    });

    it('читает опубликованную версию с versionId и не даёт её править', async () => {
        const { context } = await renderScreen({ versionId: 'v1' });
        expect(repository.load).toHaveBeenCalledWith(
            expect.objectContaining({ versionId: 'v1' }),
            expect.any(AbortSignal),
        );
        expect(context.versionId).toBe('v1');

        expect(screen.queryByTestId('size-tokens-save-status')).toBeNull();
        expect(valueField()).toBeDisabled();
        expect(within(tree()).queryByRole('button', { name: /Добавить токен/ })).toBeNull();
        expect(within(inspector()).queryByRole('button', { name: 'Удалить токен' })).toBeNull();
        expect(repository.send).not.toHaveBeenCalled();
    });
    it('удаляет токен кнопкой в строке дерева по правилам инспектора', async () => {
        await renderScreen();
        // Неиспользуемый токен — тоже после подтверждения, выбор не меняется.
        fireEvent.click(within(tree()).getByRole('button', { name: 'Удалить токен spacing.4x' }));
        expect(sent('delete')).toHaveLength(0);
        fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Удалить токен' }));
        await waitFor(() => expect(sent('delete')).toHaveLength(1));
        expect(sent('delete')[0]).toMatchObject({ tokenId: 'id-spacing.4x' });
        await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
        await waitFor(() => expect(row('spacing.4x')).toBeNull());
        expect(title()).toHaveTextContent('round.m');

        // Используемый токен — после подтверждения в общем окне.
        fireEvent.click(within(tree()).getByRole('button', { name: 'Удалить токен round.m' }));
        const dialog = screen.getByRole('dialog', { name: 'Удалить токен?' });
        expect(dialog).toHaveTextContent('round.m');
        fireEvent.click(within(dialog).getByRole('button', { name: 'Не удалять' }));
        expect(screen.queryByRole('dialog')).toBeNull();
        expect(sent('delete')).toHaveLength(1);
    });

    it('не показывает удаление в дереве без права удаления', async () => {
        await renderScreen({ role: 'editor' });
        expect(within(tree()).queryByRole('button', { name: /^Удалить токен/ })).toBeNull();
    });

    it('показывает плоский список совпадений и пустой результат поиска', async () => {
        await renderScreen();
        fireEvent.click(within(tree()).getByRole('button', { name: 'Поиск' }));
        const field = within(tree()).getByRole('textbox', { name: 'Найти токен' });
        fireEvent.change(field, { target: { value: 'soft' } });
        expect(within(tree()).queryByRole('button', { name: 'Тени' })).toBeNull();
        expect(tree().querySelectorAll('[data-token-name]')).toHaveLength(3);
        fireEvent.change(field, { target: { value: 'zzzz' } });
        expect(tree()).toHaveTextContent('По вашему запросу ничего не найдено');
        // Ввод в поиск не меняет выбранный токен.
        expect(title()).toHaveTextContent('round.m');
        fireEvent.click(within(tree()).getByRole('button', { name: 'Закрыть поиск' }));
        expect(row('round.m')).toBeInTheDocument();
    });

    it('сообщает о пустом разделе без текста пустого поиска', async () => {
        state = { ...state, canEdit: false, tokens: [] };
        await renderScreen();
        expect(tree()).toHaveTextContent('В теме пока нет токенов размеров');
        expect(tree()).not.toHaveTextContent('ничего не найдено');
        expect(within(tree()).queryByRole('button', { name: 'Радиусы' })).toBeNull();
    });

    it('показывает ошибку загрузки без текста исключения и повторяет загрузку', async () => {
        repository.load.mockReset().mockRejectedValueOnce(new Error('ECONNRESET socket hang up'));
        repository.load.mockImplementation(async () => structuredClone(state));
        const context = { projectId: 'project-1', designSystemId: 'ds-1', tenantId: `tenant-${++tenantSeq}` };
        const designSystem = {
            getName: () => 'System',
            getParameters: () => ({ effectiveRole: 'maintainer' }),
        } as unknown as DesignSystem;
        render(
            <MemoryRouter>
                <SizeTokensScreen
                    context={context}
                    designSystem={designSystem}
                    theme={themeModel().theme}
                    palette={null}
                    rerender={vi.fn()}
                />
            </MemoryRouter>,
        );
        const error = await screen.findByRole('alert');
        expect(error).toHaveTextContent('Не удалось загрузить отступы, радиусы и тени');
        expect(error).toHaveTextContent('Проверьте подключение и попробуйте ещё раз.');
        expect(screen.getByTestId('size-tokens-loading')).not.toHaveTextContent('ECONNRESET');
        fireEvent.click(within(error).getByRole('button', { name: 'Повторить' }));
        await screen.findByTestId('size-tokens-screen');
        expect(repository.load).toHaveBeenCalledTimes(2);
    });

    it('переименовывает тень двойным щелчком в дереве и радиус — в шапке инспектора', async () => {
        const { values } = await renderScreen();
        fireEvent.doubleClick(row('down.soft.s'));
        let field = within(tree()).getByRole('textbox', { name: 'Новое имя down.soft.s' });
        expect(field).toHaveValue('down.soft.s');
        fireEvent.change(field, { target: { value: 'down-soft-m' } });
        fireEvent.keyDown(field, { key: 'Enter' });
        await waitFor(() => expect(tree()).toHaveTextContent('Токен down.soft.m уже есть в теме.'));
        expect(sent('rename')).toHaveLength(0);
        fireEvent.change(field, { target: { value: 'Popover Soft' } });
        fireEvent.keyDown(field, { key: 'Enter' });
        await waitFor(() => expect(row('popover-soft')).toBeInTheDocument());
        expect(sent('rename')[0]).toMatchObject({ method: 'PATCH', body: { name: 'popover-soft' } });
        // Модель темы хранит токены по имени: прежнее имя уходит, новое появляется.
        expect(values.has('down.soft.s')).toBe(false);
        expect(values.has('popover-soft')).toBe(true);

        fireEvent.click(row('round.m'));
        fireEvent.doubleClick(within(inspector()).getByRole('button', { name: 'Имя токена' }));
        field = within(inspector()).getByRole('textbox', { name: 'Имя токена' });
        expect(field).toHaveValue('round.m');
        fireEvent.change(field, { target: { value: 'round.medium' } });
        fireEvent.keyDown(field, { key: 'Enter' });
        await waitFor(() => expect(title()).toHaveTextContent('round.medium'));
        expect(sent('rename')[1].body).toEqual({ name: 'medium' });
    });

    it('отключённый токен отмечен в дереве, «Включить» включает его', async () => {
        disabledSizeTokens = ['round.m'];
        const { context } = await renderScreen();
        saveEnabled.mockClear();

        expect(row('round.m')).toHaveClass('is-disabled');
        expect(within(row('round.m')).getByRole('img', { name: 'Отключён' })).toBeInTheDocument();
        fireEvent.click(within(inspector()).getByRole('button', { name: 'Включить токен' }));

        await waitFor(() =>
            expect(saveEnabled).toHaveBeenCalledWith(context, ['id-round.m'], true, ['shape', 'spacing', 'shadow']),
        );
        await waitFor(() => expect(within(row('round.m')).queryByRole('img', { name: 'Отключён' })).toBeNull());
        disabledSizeTokens = [];
    });

    it('сохраняет описание токена из шапки инспектора', async () => {
        const { context, rerender } = await renderScreen();
        describeToken.mockClear();
        const description = within(inspector()).getByRole('button', { name: 'Описание токена' });
        expect(description).toHaveTextContent('Базовый радиус компонентов.');
        fireEvent.doubleClick(description);
        const field = within(inspector()).getByRole('textbox', { name: 'Описание токена' });
        fireEvent.change(field, { target: { value: 'Радиус карточек.' } });
        fireEvent.keyDown(field, { key: 'Enter' });
        await waitFor(() =>
            expect(within(inspector()).getByRole('button', { name: 'Описание токена' })).toHaveTextContent(
                'Радиус карточек.',
            ),
        );
        expect(describeToken).toHaveBeenCalledWith(context, 'id-round.m', 'Радиус карточек.');
        expect(rerender).toHaveBeenCalled();
    });

    it('фильтр «Скрыть отключённые токены» убирает их из дерева и запоминается', async () => {
        disabledSizeTokens = ['round.m'];
        await renderScreen();
        const filter = within(tree()).getByRole('button', { name: 'Скрыть отключённые токены' });

        fireEvent.click(filter);
        expect(filter).toHaveAttribute('aria-pressed', 'true');
        expect(row('round.m')).toBeNull();
        expect(row('round.l')).not.toBeNull();
        expect(localStorage.getItem('dsb.tokens.hide-disabled')).toBe('true');
        fireEvent.click(filter);
        expect(row('round.m')).not.toBeNull();
        disabledSizeTokens = [];
        localStorage.removeItem('dsb.tokens.hide-disabled');
    });

    it('в режиме просмотра показывает отключённый токен без кнопок включения и отключения', async () => {
        disabledSizeTokens = ['round.m'];
        await renderScreen({ readOnly: true });

        expect(within(row('round.m')).getByRole('img', { name: 'Отключён' })).toBeInTheDocument();
        expect(within(inspector()).getByRole('img', { name: 'Отключён' })).toBeInTheDocument();
        expect(within(inspector()).queryByRole('button', { name: 'Включить токен' })).toBeNull();
        expect(within(inspector()).queryByRole('button', { name: 'Отключить токен' })).toBeNull();
        disabledSizeTokens = [];
    });

    it('отключение используемого размера спрашивает подтверждение со списком компонентов', async () => {
        await renderScreen();
        saveEnabled.mockClear();

        fireEvent.click(within(inspector()).getByRole('button', { name: 'Отключить токен' }));
        // `round.m` используют Slider и EmptyState: список приходит в ответе раздела.
        expect(screen.getByRole('dialog', { name: 'Отключить токен?' })).toHaveTextContent('Slider, EmptyState');
        expect(saveEnabled).not.toHaveBeenCalled();
        fireEvent.click(screen.getByRole('button', { name: 'Отключить' }));
        await waitFor(() =>
            expect(saveEnabled).toHaveBeenCalledWith(expect.anything(), ['id-round.m'], false, expect.any(Array)),
        );
        await waitFor(() => expect(within(row('round.m')).getByRole('img', { name: 'Отключён' })).toBeInTheDocument());
    });

    it('не даёт править описание в режиме просмотра', async () => {
        await renderScreen({ readOnly: true });
        expect(within(inspector()).queryByRole('button', { name: 'Описание токена' })).toBeNull();
        expect(inspector()).toHaveTextContent('Базовый радиус компонентов.');
    });

    it('сбрасывает изменения токена: кнопка доступна только у изменённого токена', async () => {
        await renderScreen();
        expect(within(inspector()).getByRole('button', { name: 'Сбросить изменения токена' })).toBeDisabled();
        cleanup();
        await renderScreen({ changedTokenNames: new Set(['round.m']) });
        fireEvent.click(within(inspector()).getByRole('button', { name: 'Сбросить изменения токена' }));
        expect(tokenReset.reset).toHaveBeenCalledTimes(1);
        expect(tokenReset.reset.mock.calls[0][0].size).toBe(1);
    });

    it('показывает шапку «Предпросмотр» с кнопкой платформы без стрелки и без «+» у полей', async () => {
        await renderScreen();
        choosePlatform('Android');
        expect(within(inspector()).queryByRole('button', { name: 'Своё значение платформы' })).toBeNull();
        const header = screen.getByText('Предпросмотр').closest('header') as HTMLElement;
        const trigger = within(header).getByRole('button', { name: 'Платформа: Android' });
        expect(trigger.querySelectorAll('svg')).toHaveLength(1);
    });

    it('показывает значения выбранной платформы в инспекторе и на борде и запоминает выбор', async () => {
        state = {
            ...state,
            tokens: state.tokens.map((token) =>
                token.name === 'round.l'
                    ? { ...token, platforms: { ios: 18 }, native: { ios: 18, android: 16 } }
                    : token,
            ) as SizeToken[],
        };
        await renderScreen();
        const tile = () => within(board()).getByRole('button', { name: 'round.l' });
        expect(screen.getByRole('button', { name: 'Платформа: Web' })).toBeInTheDocument();
        expect(tile()).toHaveTextContent('L16');
        expect(row('round.l')).toHaveTextContent('L16 px');

        choosePlatform('iOS');
        expect(screen.getByRole('button', { name: 'Платформа: iOS' })).toBeInTheDocument();
        expect(localStorage.getItem('dsb.tokens.platform')).toBe('ios');
        // round.m без своего значения iOS: поле показывает веб, правка сделает его своим.
        expect(valueField()).toHaveValue('12');
        expect(valueField()).toBeEnabled();
        expect(screen.queryByTestId('override-ios')).toBeNull();
        // Борд и дерево показывают число iOS: своё у round.l, у остальных — из веба.
        expect(tile()).toHaveTextContent('L18');
        expect(row('round.l')).toHaveTextContent('L18 px');
        expect(row('round.m')).toHaveTextContent('M12 px');
        expect(within(board()).getByRole('button', { name: 'round.m' })).toHaveTextContent('M12');
        fireEvent.click(tile());
        expect(valueField()).toHaveValue('18');
        expect(valueField()).toBeInTheDocument();
        expect(repository.send).not.toHaveBeenCalled();

        // Выбор сохраняется после повторного открытия раздела.
        cleanup();
        await renderScreen();
        expect(screen.getByRole('button', { name: 'Платформа: iOS' })).toBeInTheDocument();
        expect(within(board()).getByRole('button', { name: 'round.l' })).toHaveTextContent('L18');
    });

    it('меняет и запоминает ширины дерева и инспектора в пределах Figma', async () => {
        await renderScreen();
        const sidebar = screen.getByRole('separator', { name: 'Ширина сайдбара' });
        const panel = screen.getByRole('separator', { name: 'Ширина инспектора' });
        expect(sidebar).toHaveAttribute('aria-valuenow', '280');
        expect(panel).toHaveAttribute('aria-valuenow', '320');
        fireEvent.keyDown(sidebar, { key: 'End' });
        fireEvent.keyDown(sidebar, { key: 'ArrowRight' });
        fireEvent.keyDown(panel, { key: 'ArrowLeft', shiftKey: true });
        expect(sidebar).toHaveAttribute('aria-valuenow', '320');
        expect(panel).toHaveAttribute('aria-valuenow', '336');
        fireEvent.keyDown(panel, { key: 'Home' });
        expect(panel).toHaveAttribute('aria-valuenow', '280');
        expect(JSON.parse(localStorage.getItem('ds_size_tokens_panels') ?? '{}')).toEqual({ left: 320, right: 280 });
    });
});

it('повторное открытие после ошибки ревалидации повторяет чтение сразу', async () => {
    const view = await renderScreen();
    await waitFor(() => expect(repository.load).toHaveBeenCalledOnce());
    repository.load.mockRejectedValueOnce(new Error('temporary read failure'));
    act(() => notifyEditorDataInvalidated(view.context, new Set(['theme-tokens'])));
    await waitFor(() => expect(repository.load).toHaveBeenCalledTimes(2));
    await act(async () => {});
    await act(async () => view.unmount());
    view.remount();
    await waitFor(() => expect(repository.load).toHaveBeenCalledTimes(3));
    await waitFor(() => expect(screen.queryByText('temporary read failure')).not.toBeInTheDocument());
});
