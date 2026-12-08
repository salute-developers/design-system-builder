import { sectionReadyTimeoutMs } from '../config/timeouts.ts';
import type { Locator, Response, Page, Request, TestInfo } from '@playwright/test';

type LoadOptions = Readonly<{
    /** Only mandatory reads of the current project/design system, never background compatibility checks. */
    requiredReads?: readonly string[];
    expectedURL?: string;
    restore?: () => Promise<void>;
}>;

/** Диагностика загрузки и opt-in reload безопасных переходов без повторения действий UI. */
export class PageReadiness {
    private readonly pending = new Map<Request, number>();
    private readonly failures: Array<{ path: string; error: string; elapsedMs: number; at: number }> = [];
    private reported = false;
    private writeCount = 0;
    private readonly writes = new Set<Request>();
    private readonly page: Page;
    private readonly info: TestInfo;

    constructor(page: Page, info: TestInfo) {
        this.page = page;
        this.info = info;
        page.on('request', this.started);
        page.on('requestfinished', this.finished);
        page.on('response', this.responded);
        page.on('requestfailed', this.failed);
    }

    private readonly started = (request: Request) => {
        if (['POST', 'PUT', 'PATCH', 'DELETE'].includes(request.method())) {
            this.writeCount += 1;
            this.writes.add(request);
        }
        const path = new URL(request.url()).pathname;
        if (request.method() === 'GET' && path.startsWith('/api/') && !path.endsWith('/events')) {
            this.pending.set(request, performance.now());
        }
    };

    private readonly finished = (request: Request) => {
        this.writes.delete(request);
        this.pending.delete(request);
    };

    private readonly failed = (request: Request) => {
        this.writes.delete(request);
        const started = this.pending.get(request);
        if (started === undefined) return;
        this.pending.delete(request);
        const error = request.failure()?.errorText ?? '';
        this.failures.push({
            path: new URL(request.url()).pathname,
            error: /^net::ERR_[A-Z_]+$/u.test(error) ? error : 'NETWORK_ERROR',
            elapsedMs: Math.round(performance.now() - started),
            at: performance.now(),
        });
        if (this.failures.length > 10) this.failures.shift();
    };

    private readonly responded = (response: Response) => {
        const request = response.request();
        const started = this.pending.get(request);
        if (started === undefined || response.status() < 400) return;
        this.failures.push({
            path: new URL(response.url()).pathname,
            error: 'HTTP ' + response.status(),
            elapsedMs: Math.round(performance.now() - started),
            at: performance.now(),
        });
        if (this.failures.length > 10) this.failures.shift();
    };

    /** Opt-in recovery for read-only entry transitions; never repeats the opening action. */
    async load(
        label: string,
        open: () => Promise<void>,
        ready: () => Promise<void>,
        options: LoadOptions = {},
    ): Promise<void> {
        const enteredAt = performance.now();
        const writesBefore = this.writeCount;
        const initialStatus = await this.page
            .getByRole('status')
            .evaluateAll((nodes) =>
                nodes.map((node) => node.getAttribute('aria-label') || node.textContent?.trim() || ''),
            );
        const unsaved = this.page.locator(
            '.editor-autosave-status.is-pending, .editor-autosave-status.is-saving, .editor-autosave-status.is-error',
        );
        const dirtyPattern = /^(Ожидает сохранения|Сохраняется|Есть несохранённые|Не сохранено|Ошибка сохранения)/u;
        const unsafeBefore =
            this.writes.size > 0 ||
            (await unsaved.count()) > 0 ||
            initialStatus.some((text) => dirtyPattern.test(text.trim()));
        await open();
        const expected = new URL(options.expectedURL ?? this.page.url(), this.page.url());
        const scope = expected.pathname.match(/^\/projects\/([^/]+)\/design-systems\/([^/]+)/u);
        const isRequired = (path: string) => {
            if (!scope) return false;
            const project = '/api/projects/' + scope[1];
            const system = project + '/design-systems/' + scope[2];
            if (path !== project && path !== project + '/members' && path !== system && !path.startsWith(system + '/'))
                return false;
            const resource = path === project ? 'project' : (path.split('/').at(-1) ?? '');
            return options.requiredReads?.includes(resource) ?? false;
        };
        const since = Math.min(
            enteredAt,
            ...[...this.pending]
                .filter(([request]) => isRequired(new URL(request.url()).pathname))
                .map(([, started]) => started),
        );
        const verifyAddress = () => {
            const actual = new URL(this.page.url());
            const preserved = [
                'versionId',
                'historyVersionId',
                ...(expected.searchParams.has('tokenId') ? ['tokenId'] : []),
            ];
            if (
                actual.origin !== expected.origin ||
                actual.pathname !== expected.pathname ||
                preserved.some((key) => actual.searchParams.get(key) !== expected.searchParams.get(key))
            ) {
                throw new Error('Загрузка изменила ожидаемый раздел, тему, выбранный токен или версию.');
            }
        };
        try {
            await ready();
            verifyAddress();
        } catch (error) {
            const timedOut = error instanceof Error && /timeout/iu.test(error.name + ' ' + error.message);
            const loading = await this.page
                .getByRole('status')
                .evaluateAll((nodes) =>
                    nodes.map((node) => node.getAttribute('aria-label') || node.textContent?.trim() || ''),
                )
                .catch(() => []);
            const alerts = await this.page
                .getByRole('alert')
                .allTextContents()
                .catch(() => []);
            const relevantFailures = this.failures.filter((read) => read.at >= since && isRequired(read.path));
            const permanentFailure = relevantFailures.some((read) => /^HTTP 4\d\d$/u.test(read.error));
            const blockedRead =
                [...this.pending.keys()].some((request) => isRequired(new URL(request.url()).pathname)) ||
                relevantFailures.some(
                    (read) =>
                        /^HTTP 5\d\d$/u.test(read.error) ||
                        (read.error.startsWith('net::ERR_') && read.error !== 'net::ERR_ABORTED'),
                );
            const stalled =
                blockedRead ||
                loading.some((text) => /^(Загружаем|Загрузка|Открываем раздел)/u.test(text)) ||
                alerts.some((text) => /(?:не удалось|ошибка).*(?:загруз|получ)/iu.test(text));
            const dirty = [...loading, ...alerts].some((text) => dirtyPattern.test(text.trim()));
            if (
                unsafeBefore ||
                !timedOut ||
                !stalled ||
                permanentFailure ||
                dirty ||
                (await unsaved.count()) ||
                this.writes.size ||
                this.writeCount !== writesBefore
            ) {
                await this.report(label);
                throw error;
            }
            await this.report(label + ': до однократного reload');
            // A transitional route may finish naturally after reload, but it must belong to the same theme.
            const current = new URL(this.page.url());
            if (
                current.origin !== expected.origin ||
                current.pathname.split('/').slice(0, -1).join('/') !==
                    expected.pathname.split('/').slice(0, -1).join('/')
            ) {
                throw error;
            }
            this.info.annotations.push({ type: 'load-recovery', description: label + ': один reload' });
            if (this.info.timeout > 0) this.info.setTimeout(this.info.timeout + sectionReadyTimeoutMs + 20_000);
            this.reported = false;
            await this.run(label + ': после reload', async () => {
                await this.page.reload({ waitUntil: 'commit' });
                await options.restore?.();
                await ready();
                verifyAddress();
            });
        }
    }

    /** Shared readiness budget, with at most one recovery for this entry. */
    async section(label: string, content: Locator, options: LoadOptions = {}): Promise<void> {
        await this.load(
            label,
            async () => {},
            async () => {
                await content.waitFor({ state: 'visible', timeout: sectionReadyTimeoutMs });
            },
            options,
        );
    }

    async waitFor(
        label: string,
        locator: Locator,
        options: Readonly<{ timeout: number; state?: 'visible' | 'hidden' }>,
    ): Promise<void> {
        await this.run(label, () => locator.waitFor({ state: 'visible', ...options }));
    }

    async run(label: string, action: () => Promise<void>): Promise<void> {
        try {
            await action();
        } catch (error) {
            await this.report(label);
            throw error;
        }
    }

    async report(label: string): Promise<void> {
        if (this.reported) return;
        this.reported = true;
        try {
            const state = {
                stage: label,
                path: new URL(this.page.url()).pathname,
                versionId: new URL(this.page.url()).searchParams.get('versionId'),
                loading: await this.page
                    .getByRole('status')
                    .evaluateAll((nodes) =>
                        nodes.map((node) => node.getAttribute('aria-label') || node.textContent?.trim() || ''),
                    )
                    .catch(() => []),
                alerts: await this.page
                    .getByRole('alert')
                    .allTextContents()
                    .catch(() => []),
                pendingReads: [...this.pending].map(([request, started]) => ({
                    path: new URL(request.url()).pathname,
                    elapsedMs: Math.round(performance.now() - started),
                })),
                failedReads: this.failures.map(({ at: _at, ...read }) => read),
            };
            await this.info.attach('page-readiness', {
                body: JSON.stringify(state, null, 2),
                contentType: 'application/json',
            });
            console.warn(
                '[e2e:page] ' +
                    label +
                    '; незавершённых GET=' +
                    state.pendingReads.length +
                    '; ошибок GET=' +
                    state.failedReads.length +
                    '; см. page-readiness.',
            );
        } catch {
            console.warn('[e2e:page] ' + label + '; диагностика недоступна; исходная ошибка сохранена.');
        }
    }

    dispose(): void {
        this.page.off('request', this.started);
        this.page.off('requestfinished', this.finished);
        this.page.off('response', this.responded);
        this.page.off('requestfailed', this.failed);
        this.pending.clear();
    }
}
