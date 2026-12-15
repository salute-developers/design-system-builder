import { expect } from '@playwright/test';
import { authenticatedRequest } from './authentication.ts';
import type { Session } from './authentication.ts';

type ComponentLink = { id: string; designSystemId: string };

/** Минимальная ДС для публикации токенов и тем. Глобальный каталог не изменяется. */
export async function prepareTokenPublication(
    systemURL: string,
    designSystemId: string,
    session: Session,
): Promise<void> {
    const url = systemURL + '/design-system-components';
    const response = await authenticatedRequest(session, url, 'GET', [200]);
    const links: unknown = await response.json();
    expect(Array.isArray(links), 'Связи компонентов собственной ДС').toBe(true);
    // Проверяем весь список до первой записи.
    for (const link of links as ComponentLink[]) {
        expect(link).toMatchObject({ id: expect.stringMatching(/\S/u), designSystemId });
    }
    for (const link of links as ComponentLink[]) {
        const removed = await authenticatedRequest(session, url + '/' + encodeURIComponent(link.id), 'DELETE', [200]);
        await removed.arrayBuffer();
    }
    const remaining = await authenticatedRequest(session, url, 'GET', [200]);
    expect(await remaining.json(), 'Публикационный baseline не содержит компонентов').toEqual([]);
    const compatibility = await authenticatedRequest(session, systemURL + '/compatibility', 'GET', [200]);
    expect(await compatibility.json(), 'Baseline проходит реальную проверку совместимости').toMatchObject({
        blockingCount: 0,
    });
}
