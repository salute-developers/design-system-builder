import { expect, it } from 'vitest';
import { apiRequest } from './apiRequest';

it('читает код и курсор из их полей и не принимает сообщение об ошибке за код', async () => {
    const request = (data: object) =>
        apiRequest(() => Promise.reject({ isAxiosError: true, response: { status: 422, data } }));
    await expect(request({ error: 'Forbidden' })).rejects.toMatchObject({ code: undefined });
    await expect(request({ code: 'COMPOSE_SEED_CORE_INCOMPATIBLE', details: { nextCursor: 'latest' } }))
        .rejects.toMatchObject({ code: 'COMPOSE_SEED_CORE_INCOMPATIBLE', nextCursor: 'latest' });
});
