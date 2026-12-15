import { randomUUID } from 'node:crypto';
type JournalActionDto = Readonly<{
    actionId: string; grouped: boolean; entityType: string; entityId: string; operation: string;
}>;
export type JournalActionPageDto = Readonly<{
    items: JournalActionDto[]; snapshot: string; nextCursor?: string | null;
}>;
export type JournalActionDetailsDto = Readonly<{
    actionId: string;
    items: ReadonlyArray<Readonly<{ entityType: string; entityId: string; editRevision: number }>>;
}>;
import { expect } from '@playwright/test';
import { authenticatedRequest } from './authentication.ts';
import type { Session } from './authentication.ts';

export type PublishedVersion = Readonly<{
    id: string;
    designSystemId: string;
    version: string;
    changelog: string;
}>;

/** Подготовка публикаций только внутри отдельной ДС текущего теста. */
export class VersionsApi {
    readonly createURL: string;
    private readonly systemURL: string;
    private readonly designSystemId: string;
    private readonly projectId: string;
    private readonly session: Session;

    constructor(gatewayBaseURL: string, projectId: string, designSystemId: string, session: Session) {
        this.systemURL = new URL(
            `api/projects/${encodeURIComponent(projectId)}/design-systems/${encodeURIComponent(designSystemId)}`,
            gatewayBaseURL,
        ).href;
        this.createURL = this.systemURL + '/versions';
        this.designSystemId = designSystemId;
        this.projectId = projectId;
        this.session = session;
    }

    revertURL(changeId: string): string {
        return this.systemURL + '/changes/' + encodeURIComponent(changeId) + '/revert';
    }

    revertByAddressURL(): string {
        return this.systemURL + '/changes/revert-by-address';
    }

    async publish(version: string, changelog: string): Promise<PublishedVersion> {
        const current = await authenticatedRequest(this.session, this.systemURL, 'GET', [200]);
        const raw: unknown = await current.json();
        expect(raw, 'Свежий черновик собственной обычной ДС').toMatchObject({
            id: this.designSystemId,
            projectId: this.projectId,
            isTechnical: false,
            draftId: expect.stringMatching(/\S/u),
            draftRevision: expect.any(Number),
        });
        const { draftId, draftRevision } = raw as { draftId: string; draftRevision: number };
        expect(Number.isSafeInteger(draftRevision) && draftRevision >= 0).toBe(true);
        const response = await authenticatedRequest(
            this.session,
            this.createURL,
            'POST',
            [201, 409],
            { draftId, draftRevision, version, changelog },
            randomUUID(),
            undefined,
            60_000, // Publication setup: one POST, including slow snapshot creation.
        );
        if (response.status === 409) {
            const failure = (await response.json()) as { code?: unknown };
            const code =
                typeof failure.code === 'string' && /^[A-Z0-9_]+$/u.test(failure.code)
                    ? failure.code
                    : 'UNKNOWN_CONFLICT';
            throw new Error('Публикация тестовой ДС: HTTP 409; code=' + code);
        }
        const published: unknown = await response.json();
        expect(published, 'Создана публикация своей ДС с заданными метаданными').toMatchObject({
            id: expect.stringMatching(/\S/u),
            designSystemId: this.designSystemId,
            version,
            changelog,
        });
        return { id: (published as { id: string }).id, designSystemId: this.designSystemId, version, changelog };
    }

    async changesCount(): Promise<number> {
        // Техническое чтение подготовки: одна попытка до 30s вместо двух обрываемых на 10s запросов.
        const response = await authenticatedRequest(
            this.session,
            this.systemURL + '/changes/actions?limit=1',
            'GET',
            [200],
            undefined,
            undefined,
            { timeoutMs: 30_000, attempts: 1 },
        );
        const raw: unknown = await response.json();
        expect(raw, 'Сводка журнала своей ДС').toMatchObject({ summary: { total: expect.any(Number) } });
        const { total } = (raw as { summary: { total: number } }).summary;
        expect(Number.isSafeInteger(total) && total >= 0, 'Число изменений — неотрицательное целое').toBe(true);
        return total;
    }

    revertActionURL(actionId: string): string {
        return this.systemURL + '/changes/actions/' + encodeURIComponent(actionId) + '/revert';
    }

    async changes(): Promise<JournalActionDto[]> {
        const items: JournalActionDto[] = [];
        let cursor: string | null | undefined;
        do {
            const query = new URLSearchParams({ limit: '200', ...(cursor ? { cursor } : {}) });
            const response = await authenticatedRequest(this.session, this.systemURL + '/changes/actions?' + query, 'GET', [200]);
            const page = await response.json() as JournalActionPageDto;
            expect(Array.isArray(page.items), 'Страница действий своей ДС').toBe(true);
            items.push(...page.items);
            cursor = page.nextCursor;
        } while (cursor);
        return items;
    }
}
