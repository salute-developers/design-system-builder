import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { FormEvent } from 'react';
import { authService, designSystemsApi } from '../../api';
import { ApiError } from '../../shared/data/apiRequest';
import { useCreateDesignSystem } from './useCreateDesignSystem';

const event = { preventDefault() {} } as FormEvent<HTMLFormElement>;
const incompatible = new ApiError(
    422,
    'COMPOSE_SEED_CORE_INCOMPATIBLE',
    'Core 1.1.0: Button.color не поддерживает pressed',
);
const option = { id: 'first', version: '1.0.0' };
function form() {
    const view = renderHook(() => useCreateDesignSystem('project', 'Platform', vi.fn()));
    act(() => view.result.current.setName('Новая ДС'));
    return view;
}
beforeEach(() => {
    vi.spyOn(authService, 'getUserKey').mockReturnValue('user');
});
afterEach(() => {
    sessionStorage.clear();
    vi.restoreAllMocks();
});

it('сохраняет причину и название, пропускает пустую промежуточную страницу, передаёт явный выбор', async () => {
    const create = vi
        .spyOn(designSystemsApi, 'create')
        .mockRejectedValueOnce(new ApiError(422, incompatible.code, incompatible.publicMessage, undefined, 'latest'))
        .mockRejectedValueOnce(new ApiError(403));
    const options = vi
        .spyOn(designSystemsApi, 'composeCoreOptions')
        .mockResolvedValueOnce({ channel: 'dev', releases: [], nextCursor: 'continue' })
        .mockResolvedValueOnce({ channel: 'dev', releases: [option] });
    const { result } = form();
    await act(() => result.current.submit(event));
    expect(result.current.error).toContain('pressed');
    expect(result.current.name).toBe('Новая ДС');
    expect(options.mock.calls[0][1]).toBe('latest');
    expect(options.mock.calls[1][1]).toBe('continue');
    expect(result.current.selected).toBe('first');
    await act(() => result.current.submit(event));
    expect(create.mock.calls[1][1].composeCoreReleaseId).toBe('first');
    expect(create.mock.calls[1][2]).not.toBe(create.mock.calls[0][2]);
    expect(result.current.error).toContain('прав');
});

it('отличает дефект пакета от несовместимости', async () => {
    vi.spyOn(designSystemsApi, 'create').mockRejectedValue(
        new ApiError(422, 'COMPOSE_SEED_INVALID', 'Отсутствует токен accent'),
    );
    const options = vi.spyOn(designSystemsApi, 'composeCoreOptions');
    const { result } = form();
    await act(() => result.current.submit(event));
    expect(result.current.error).toContain('accent');
    expect(options).not.toHaveBeenCalled();
});

it('различает прерванную проверку и завершённый поиск без совпадений', async () => {
    vi.spyOn(designSystemsApi, 'create').mockRejectedValue(incompatible);
    vi.spyOn(designSystemsApi, 'composeCoreOptions')
        .mockRejectedValueOnce(new ApiError(500, undefined, undefined, 'request-123'))
        .mockResolvedValueOnce({ channel: 'dev', releases: [] });
    const { result } = form();
    await act(() => result.current.submit(event));
    expect(result.current.error).toContain('Повторите проверку');
    expect(result.current.error).toContain('request-123');
    await act(() => result.current.search());
    expect(result.current.error).toContain('В канале dev не найдено совместимых релизов');
    expect(result.current.submitDisabled).toBe(true);
});

it('после потери ответа восстанавливает исходное тело и ключ только для исходного пользователя', async () => {
    const identity = vi.spyOn(authService, 'getUserKey').mockReturnValue('user');
    const create = vi.spyOn(designSystemsApi, 'create').mockRejectedValue(new ApiError(null));
    const first = form();
    await act(() => first.result.current.submit(event));
    expect(first.result.current.locked).toBe(true);
    first.unmount();
    identity.mockReturnValue('other');
    const other = renderHook(() => useCreateDesignSystem('project', 'Platform', vi.fn()));
    expect(other.result.current.name).toBe('');
    other.unmount();
    identity.mockReturnValue('user');
    const original = renderHook(() => useCreateDesignSystem('project', 'Renamed', vi.fn()));
    expect(original.result.current.name).toBe('Новая ДС');
    await act(() => original.result.current.submit(event));
    expect(create.mock.calls[1]).toEqual(create.mock.calls[0]);
});

it('двойное подтверждение до ответа сервера отправляет одну команду', async () => {
    let finish!: (reason: Error) => void;
    const pending = new Promise<never>((_, reject) => {
        finish = reject;
    });
    const create = vi.spyOn(designSystemsApi, 'create').mockReturnValue(pending);
    const { result } = form();
    await act(async () => {
        const first = result.current.submit(event);
        const second = result.current.submit(event);
        expect(create).toHaveBeenCalledTimes(1);
        finish(new ApiError(403));
        await Promise.all([first, second]);
    });
    expect(result.current.error).toContain('прав');
});

it('сбрасывает устаревшие варианты и проверяет каталог с начала, когда курсор уже недоступен', async () => {
    vi.spyOn(designSystemsApi, 'create').mockRejectedValue(incompatible);
    const replacement = { id: 'replacement', version: '1.0.1' };
    const catalog = vi
        .spyOn(designSystemsApi, 'composeCoreOptions')
        .mockResolvedValueOnce({ channel: 'dev', releases: [option], nextCursor: 'expired' })
        .mockRejectedValueOnce(new ApiError(409, 'COMPOSE_SEED_RELEASE_UNAVAILABLE'))
        .mockResolvedValueOnce({ channel: 'dev', releases: [replacement] });
    const { result } = form();
    await act(() => result.current.submit(event));
    expect(result.current.selected).toBe(option.id);
    await act(() => result.current.search());
    expect(result.current.releases).toEqual([]);
    expect(result.current.submitDisabled).toBe(true);
    await act(() => result.current.search());
    expect(catalog.mock.calls.map(([, cursor]) => cursor)).toEqual([undefined, 'expired', undefined]);
    expect(result.current.selected).toBe(replacement.id);
    expect(result.current.submitDisabled).toBe(false);
});

it('отказ записи ключа оставляет форму открытой без POST и позволяет повторить после восстановления хранилища', async () => {
    const create = vi.spyOn(designSystemsApi, 'create').mockRejectedValue(new ApiError(403));
    const { result } = form();
    const write = vi.spyOn(Object.getPrototypeOf(window.sessionStorage), 'setItem').mockImplementation(() => {
        throw new DOMException('Storage quota exceeded', 'QuotaExceededError');
    });
    await act(() => result.current.submit(event));
    expect(create).not.toHaveBeenCalled();
    expect(result.current.error).toContain('Запрос не отправлен');
    expect(result.current.name).toBe('Новая ДС');
    expect(result.current.locked).toBe(false);
    write.mockRestore();
    await act(() => result.current.submit(event));
    expect(create).toHaveBeenCalledTimes(1);
});

it('конфликт хеша завершает попытку и разрешает новую команду после возврата в форму', async () => {
    const create = vi
        .spyOn(designSystemsApi, 'create')
        .mockRejectedValueOnce(new ApiError(409, 'IDEMPOTENCY_KEY_REUSED'))
        .mockRejectedValueOnce(new ApiError(403));
    const first = form();
    await act(() => first.result.current.submit(event));
    expect(first.result.current.error).toContain('список дизайн-систем');
    expect(first.result.current.locked).toBe(false);
    first.unmount();
    const reopened = renderHook(() => useCreateDesignSystem('project', 'Platform', vi.fn()));
    expect(reopened.result.current.submitLabel).toBe('Создать');
    expect(reopened.result.current.name).toBe('Новая ДС');
    await act(() => reopened.result.current.submit(event));
    expect(create.mock.calls[1][2]).not.toBe(create.mock.calls[0][2]);
});

it('поздний успех закрытой формы оставляет ключ для формы, которая подтвердит создание', async () => {
    type System = Awaited<ReturnType<typeof designSystemsApi.create>>;
    let confirm!: (system: System) => void;
    const pending = new Promise<System>((resolve) => {
        confirm = resolve;
    });
    const create = vi
        .spyOn(designSystemsApi, 'create')
        .mockReturnValueOnce(pending)
        .mockRejectedValueOnce(new ApiError(403));
    const first = form();
    let submission: Promise<void> | undefined;
    act(() => {
        submission = first.result.current.submit(event);
    });
    first.unmount();
    const waiting = renderHook(() => useCreateDesignSystem('project', 'Platform', vi.fn()));
    expect(waiting.result.current.locked).toBe(true);
    await act(async () => {
        confirm({ id: 'created', name: 'Новая ДС', projectId: 'project', tenantCount: 0, themePreviews: [] });
        await submission;
    });
    waiting.unmount();
    const next = renderHook(() => useCreateDesignSystem('project', 'Platform', vi.fn()));
    expect(next.result.current.submitLabel).toBe('Проверить результат создания');
    await act(() => next.result.current.submit(event));
    expect(create.mock.calls[1]).toEqual(create.mock.calls[0]);
});

it('после постоянного отказа можно начать новую попытку с новым ключом', async () => {
    const create = vi.spyOn(designSystemsApi, 'create').mockRejectedValue(new ApiError(403));
    const { result } = form();
    await act(() => result.current.submit(event));
    expect(result.current.canRestart).toBe(true);
    act(() => result.current.restart());
    expect(result.current.locked).toBe(false);
    expect(result.current.name).toBe('');
    expect(sessionStorage.length).toBe(0);
    act(() => result.current.setName('Другая ДС'));
    await act(() => result.current.submit(event));
    expect(create.mock.calls[1][2]).not.toBe(create.mock.calls[0][2]);
});

it('сохраняет выбор при занятой проверке и заменяет список после успешного обновления', async () => {
    const other = { id: 'other', version: '0.9.0' };
    vi.spyOn(designSystemsApi, 'create').mockRejectedValue(incompatible);
    const catalog = vi.spyOn(designSystemsApi, 'composeCoreOptions')
        .mockResolvedValueOnce({ channel: 'dev', releases: [option, other] })
        .mockResolvedValueOnce({ channel: 'dev', releases: [], nextCursor: 'next' })
        .mockRejectedValueOnce(new ApiError(409, 'COMPOSE_SEED_PROBE_BUSY'))
        .mockResolvedValueOnce({ channel: 'dev', releases: [option] });
    const { result } = form();
    await act(() => result.current.submit(event));
    act(() => result.current.select(other.id));
    await act(() => result.current.search());
    expect(result.current.selected).toBe(other.id);
    expect(result.current.submitDisabled).toBe(false);
    await act(() => result.current.search());
    expect(catalog.mock.calls.map(([, cursor]) => cursor)).toEqual([undefined, undefined, 'next', 'next']);
    expect(result.current.releases).toEqual([option]);
    expect(result.current.selected).toBe(option.id);
});

it.each([new ApiError(403), new ApiError(409, 'COMPOSE_SEED_CORE_UNAVAILABLE')])(
    'убирает прежний выбор после отзыва доступа или опустевшего канала',
    async (failure) => {
        vi.spyOn(designSystemsApi, 'create').mockRejectedValue(incompatible);
        vi.spyOn(designSystemsApi, 'composeCoreOptions')
            .mockResolvedValueOnce({ channel: 'dev', releases: [option] })
            .mockRejectedValueOnce(failure);
        const { result } = form();
        await act(() => result.current.submit(event));
        expect(result.current.selected).toBe(option.id);
        await act(() => result.current.search());
        expect(result.current.releases).toEqual([]);
        expect(result.current.submitDisabled).toBe(true);
    },
);
