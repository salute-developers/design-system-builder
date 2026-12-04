import { expect } from '@playwright/test';
import { authenticatedRequest } from './authentication.ts';
import type { Session } from './authentication.ts';

type CoreRelease = { releaseId: string; platform: string };
type CoreSettings = { context: { designSystemId: string; draftId: string; coreSelectionRevision: number } };

/** Закрепляет доступный Web Core в собственной ДС теста компонентов. */
export async function selectWebCore(systemURL: string, designSystemId: string, session: Session): Promise<void> {
    const settingsResponse = await authenticatedRequest(session, systemURL + '/core-settings', 'GET', [200]);
    const settings: CoreSettings = await settingsResponse.json();
    expect(settings.context).toMatchObject({
        designSystemId,
        draftId: expect.any(String),
        coreSelectionRevision: expect.any(Number),
    });
    const catalog = async (channel: 'stable' | 'dev'): Promise<CoreRelease[]> => {
        const url = new URL(systemURL + '/core-releases');
        url.searchParams.set('platform', 'web');
        url.searchParams.set('channel', channel);
        const response = await authenticatedRequest(session, url.href, 'GET', [200]);
        const releases: unknown = await response.json();
        expect(Array.isArray(releases), 'Каталог релизов Web Core').toBe(true);
        return releases as CoreRelease[];
    };
    let channel: 'stable' | 'dev' = 'stable';
    let release = (await catalog(channel))[0];
    if (!release) {
        channel = 'dev';
        release = (await catalog(channel))[0];
    }
    expect(release, 'Для импорта конфигурации нужен опубликованный Web Core').toMatchObject({
        releaseId: expect.stringMatching(/\S/u),
        platform: 'web',
    });
    const response = await authenticatedRequest(session, systemURL + '/core-settings/web', 'PUT', [200], {
        channel,
        releaseId: release!.releaseId,
        expectedDraftId: settings.context.draftId,
        expectedCoreSelectionRevision: settings.context.coreSelectionRevision,
    });
    expect(await response.json(), 'Web Core закреплён за тестовой ДС').toMatchObject({
        context: {
            coreReleases: expect.arrayContaining([
                expect.objectContaining({ releaseId: release!.releaseId, platform: 'web' }),
            ]),
        },
    });
}
