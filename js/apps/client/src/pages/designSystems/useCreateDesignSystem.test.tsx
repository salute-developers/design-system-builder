import { act, renderHook, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { FormEvent } from 'react';
import { authService, designSystemsApi } from '../../api';
import { ApiError } from '../../shared/data/apiRequest';
import { useCreateDesignSystem } from './useCreateDesignSystem';

const event = { preventDefault() {} } as FormEvent<HTMLFormElement>;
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

it.each([
    ['COMPOSE_SEED_NO_COMPATIBLE_CORE', 'Compose', undefined],
    ['WEB_SEED_INVALID', 'Web', 'Нет токена accent'],
    ['WEB_SEED_INVALID', 'Web', 'Ошибка Web'],
])('указывает платформу один раз для %s (%s, %s)', async (code, platform, message) => {
    vi.spyOn(designSystemsApi, 'startCreation').mockRejectedValue(new ApiError(422, code, message));
    const { result } = form();
    await act(() => result.current.submit(event));
    expect(result.current.error?.split(platform)).toHaveLength(2);
    if (message) expect(result.current.error).toContain(message);
});

it('сохраняет канал и не повторяет рекомендацию сервера', async () => {
    const message = 'В канале stable отсутствует plasma-new-hope. Попросите администратора зарегистрировать релиз.';
    vi.spyOn(designSystemsApi, 'startCreation').mockRejectedValue(new ApiError(409, 'WEB_SEED_CORE_UNAVAILABLE', message));
    const { result } = form();
    await act(() => result.current.submit(event));
    expect(result.current.error).toBe(`Web — ${message}`);
});

it('отличает дефект пакета от несовместимости', async () => {
    vi.spyOn(designSystemsApi, 'startCreation').mockRejectedValue(
        new ApiError(422, 'COMPOSE_SEED_INVALID', 'Отсутствует токен accent'),
    );
    const options = vi.spyOn(designSystemsApi, 'composeCoreOptions');
    const { result } = form();
    await act(() => result.current.submit(event));
    expect(result.current.error).toContain('Compose');
    expect(result.current.error).toContain('accent');
    expect(options).not.toHaveBeenCalled();
});

it('после потери ответа восстанавливает исходное тело и ключ только для исходного пользователя', async () => {
    const identity = vi.spyOn(authService, 'getUserKey').mockReturnValue('user');
    const create = vi.spyOn(designSystemsApi, 'startCreation').mockRejectedValue(new ApiError(null));
    const first = form();
    act(() => first.result.current.togglePlatform('compose'));
    await act(() => first.result.current.submit(event));
    expect(create.mock.calls[0][1].seedPlatforms).toEqual(['web']);
    expect(first.result.current.locked).toBe(true);
    first.unmount();
    identity.mockReturnValue('other');
    const other = renderHook(() => useCreateDesignSystem('project', 'Platform', vi.fn()));
    expect(other.result.current.name).toBe('');
    other.unmount();
    identity.mockReturnValue('user');
    const original = renderHook(() => useCreateDesignSystem('project', 'Renamed', vi.fn()));
    expect(original.result.current.seedPlatforms).toEqual(['web']);
    expect(original.result.current.name).toBe('Новая ДС');
    await waitFor(() => expect(create).toHaveBeenCalledTimes(2));
    expect(create.mock.calls[1].slice(0, 3)).toEqual(create.mock.calls[0].slice(0, 3));
});

it('двойное подтверждение до ответа сервера отправляет одну команду', async () => {
    let finish!: (reason: Error) => void;
    const pending = new Promise<never>((_, reject) => {
        finish = reject;
    });
    const create = vi.spyOn(designSystemsApi, 'startCreation').mockReturnValue(pending);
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

it('отказ записи ключа оставляет форму открытой без POST и позволяет повторить после восстановления хранилища', async () => {
    const create = vi.spyOn(designSystemsApi, 'startCreation').mockRejectedValue(new ApiError(403));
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
        .spyOn(designSystemsApi, 'startCreation')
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

it('после постоянного отказа можно начать новую попытку с новым ключом', async () => {
    const create = vi.spyOn(designSystemsApi, 'startCreation').mockRejectedValue(new ApiError(403));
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


it('после закрытия вкладки читает сохранённую операцию и открывает темы', async () => {
    const system = { id: 'ds', name: 'ДС', projectId: 'project', tenantCount: 0, themePreviews: [] };
    const storageKey = JSON.stringify(['create-design-system', 'project', 'user']);
    sessionStorage.setItem(storageKey, JSON.stringify({
        name: 'ДС', attempt: { name: 'ДС', projectName: 'Platform', key: 'saved' },
        asynchronous: true, operationId: 'op',
    }));
    const start = vi.spyOn(designSystemsApi, 'startCreation');
    vi.spyOn(designSystemsApi, 'creationStatus').mockResolvedValue({ id: 'op', state: 'succeeded', system });
    const onCreated = vi.fn();
    renderHook(() => useCreateDesignSystem('project', 'Platform', onCreated));
    await waitFor(() => expect(onCreated).toHaveBeenCalledWith('ds'));
    expect(start).not.toHaveBeenCalled();
    expect(sessionStorage.getItem(storageKey)).toBeNull();
});

it('сообщает об исчерпании канала и сохраняет название', async () => {
    vi.spyOn(designSystemsApi, 'startCreation').mockResolvedValue({
        state: 'failed', id: 'op', status: 422,
        error: { code: 'COMPOSE_SEED_NO_COMPATIBLE_CORE', message: 'В канале stable нет совместимого Core. Button.color' },
    });
    const { result } = form();
    await act(() => result.current.submit(event));
    expect(result.current.error).toContain('Compose');
    expect(result.current.error).toContain('stable');
    expect(result.current.error).toContain('Button.color');
    expect(result.current.locked).toBe(false);
    expect(result.current.name).toBe('Новая ДС');
});

it('воспроизводит прежнюю попытку с явно выбранным релизом и исходным ключом', async () => {
    const attempt = { name: 'Старая ДС', projectName: 'Platform', key: 'saved', composeCoreReleaseId: 'old-id' };
    sessionStorage.setItem(JSON.stringify(['create-design-system', 'project', 'user']), JSON.stringify({
        name: attempt.name, attempt,
    }));
    const replay = vi.spyOn(designSystemsApi, 'create').mockRejectedValue(new ApiError(403));
    const start = vi.spyOn(designSystemsApi, 'startCreation');
    const view = renderHook(() => useCreateDesignSystem('project', 'Новое название проекта', vi.fn()));
    await act(() => view.result.current.submit(event));
    expect(replay).toHaveBeenCalledWith('project', {
        name: attempt.name, projectName: 'Platform', composeCoreReleaseId: 'old-id',
    }, 'saved');
    expect(start).not.toHaveBeenCalled();
});

it('после временной недоступности статуса проверяет ту же операцию без повторного создания', async () => {
    const attempt = { name: 'ДС', projectName: 'Platform', key: 'saved' };
    const storageKey = JSON.stringify(['create-design-system', 'project', 'user']);
    sessionStorage.setItem(storageKey, JSON.stringify({
        name: attempt.name,
        attempt,
        asynchronous: true,
        operationId: 'original',
    }));
    const system = { id: 'ds', name: 'ДС', projectId: 'project', tenantCount: 0, themePreviews: [] };
    const poll = vi.spyOn(designSystemsApi, 'creationStatus')
        .mockRejectedValueOnce(new ApiError(503))
        .mockResolvedValueOnce({ id: 'original', state: 'succeeded', system });
    const create = vi.spyOn(designSystemsApi, 'startCreation');
    const onCreated = vi.fn();
    const { result } = renderHook(() => useCreateDesignSystem('project', 'Platform', onCreated));
    await waitFor(() => expect(result.current.error).toContain('временно недоступен'));
    expect(JSON.parse(sessionStorage.getItem(storageKey)!)).toMatchObject({ attempt, operationId: 'original' });
    await act(() => result.current.submit(event));
    expect(poll.mock.calls.map(([project, id]) => [project, id])).toEqual([
        ['project', 'original'],
        ['project', 'original'],
    ]);
    expect(onCreated).toHaveBeenCalledWith(system.id);
    expect(create).not.toHaveBeenCalled();
    expect(sessionStorage.getItem(storageKey)).toBeNull();
});

it('при окончательном сбое проверки прав сохраняет название и разрешает новую попытку', async () => {
    const start = vi.spyOn(designSystemsApi, 'startCreation').mockResolvedValue({
        state: 'failed',
        id: 'original',
        status: 503,
        error: { code: 'dependency_unavailable', message: 'Dependency unavailable' },
    });
    const { result } = form();
    await act(() => result.current.submit(event));
    expect(result.current.error).toContain('проверить доступ к проекту');
    expect(result.current.locked).toBe(false);
    expect(result.current.name).toBe('Новая ДС');
    await act(() => result.current.submit(event));
    expect(start.mock.calls[0][2]).not.toBe(start.mock.calls[1][2]);
});
