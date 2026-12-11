import {
    LoadedComposePreviewManifest,
    PREVIEW_MESSAGE_TYPES,
    PREVIEW_PROTOCOL_VERSION,
    PreviewPayloadInput,
    PreviewPayloadEnvelope,
    PreviewComponentDescription,
    PreviewComponentDescriptionResult,
    PreviewDescribeEnvelope,
    PreviewDescriptionEnvelope,
    PreviewResult,
    PreviewResultEnvelope,
    PreviewExampleChange,
} from './types';

export class ComposePreviewError extends Error {}
export class ComposePreviewTimeoutError extends ComposePreviewError {}
export class ComposePreviewDisposedError extends ComposePreviewError {}
export class ComposePreviewReloadedError extends ComposePreviewError {}
export class ComposePreviewResultError extends ComposePreviewError {
    readonly result: PreviewResult;

    constructor(message: string, result: PreviewResult) {
        super(message);
        this.result = result;
    }
}

interface PendingRequest {
    resolve: (result: PreviewResult) => void;
    reject: (error: Error) => void;
    timer: ReturnType<typeof setTimeout>;
}

interface PendingDescription {
    componentId: string;
    resolve: (description: PreviewComponentDescription) => void;
    reject: (error: Error) => void;
    timer: ReturnType<typeof setTimeout>;
}

interface ComposePreviewSessionOptions {
    targetWindow: Window;
    hostWindow?: Window;
    /** Ожидание готовности плагина: загрузка Wasm может быть долгой. */
    timeoutMs?: number;
    /** Ожидание ответа на render и describe: успех приходит после отрисовки, поэтому дольше нескольких секунд ждать нечего. */
    requestTimeoutMs?: number;
    createRequestId?: () => string;
}

export class ComposePreviewSession {
    private readonly targetWindow: Window;
    private readonly hostWindow: Window;
    private readonly targetOrigin: string;
    private readonly timeoutMs: number;
    private readonly requestTimeoutMs: number;
    private readonly createRequestId: () => string;
    private readonly pending = new Map<string, PendingRequest>();
    private readonly pendingDescriptions = new Map<string, PendingDescription>();
    private readyPromise: Promise<void>;
    private resolveReady!: () => void;
    private rejectReady!: (error: Error) => void;
    private readyTimer: ReturnType<typeof setTimeout>;
    private disposed = false;
    private latestRenderId?: string;
    private readonly exampleListeners = new Set<(change: PreviewExampleChange) => void>();

    onExampleChange(listener: (change: PreviewExampleChange) => void): () => void {
        this.exampleListeners.add(listener);
        return () => {
            this.exampleListeners.delete(listener);
        };
    }

    private isReady = false;

    constructor(plugin: LoadedComposePreviewManifest, options: ComposePreviewSessionOptions) {
        this.targetWindow = options.targetWindow;
        this.hostWindow = options.hostWindow ?? window;
        this.targetOrigin = plugin.entrypointUrl.origin;
        this.timeoutMs = options.timeoutMs ?? 30_000;
        this.requestTimeoutMs = options.requestTimeoutMs ?? options.timeoutMs ?? 10_000;
        this.createRequestId = options.createRequestId ?? (() => crypto.randomUUID());
        this.readyPromise = new Promise((resolve, reject) => {
            this.resolveReady = resolve;
            this.rejectReady = reject;
        });
        void this.readyPromise.catch(() => undefined);
        this.readyTimer = setTimeout(
            () => this.rejectReady(new ComposePreviewTimeoutError('Preview plugin ready timed out')),
            this.timeoutMs,
        );
        this.hostWindow.addEventListener('message', this.handleMessage);
    }

    waitUntilReady(): Promise<void> {
        return this.readyPromise;
    }

    send(payload: PreviewPayloadInput): { requestId: string; result: Promise<PreviewResult> } {
        if (this.disposed) {
            throw new ComposePreviewDisposedError('Preview plugin session is disposed');
        }
        if (!this.isReady) {
            throw new ComposePreviewError('Preview plugin session is not ready');
        }

        const requestId = this.createRequestId();
        this.latestRenderId = requestId;
        const result = new Promise<PreviewResult>((resolve, reject) => {
            const timer = setTimeout(() => {
                this.pending.delete(requestId);
                reject(new ComposePreviewTimeoutError(`Preview plugin request ${requestId} timed out`));
            }, this.requestTimeoutMs);
            this.pending.set(requestId, { resolve, reject, timer });
        });
        const envelope: PreviewPayloadEnvelope = {
            type: PREVIEW_MESSAGE_TYPES.payload,
            protocolVersion: PREVIEW_PROTOCOL_VERSION,
            requestId,
            payload: { ...payload, requestId } as PreviewPayloadEnvelope['payload'],
        };
        this.targetWindow.postMessage(envelope, this.targetOrigin);

        return { requestId, result };
    }

    /** Описание компонента; `storyId` выбирает story (без него плагин описывает story по умолчанию). */
    describeComponent(
        componentId: string,
        storyId?: string,
    ): { requestId: string; result: Promise<PreviewComponentDescription> } {
        if (this.disposed) {
            throw new ComposePreviewDisposedError('Preview plugin session is disposed');
        }
        if (!this.isReady) {
            throw new ComposePreviewError('Preview plugin session is not ready');
        }
        if (!componentId.trim()) {
            throw new ComposePreviewError('Preview plugin componentId must not be empty');
        }

        const requestId = this.createRequestId();
        const result = new Promise<PreviewComponentDescription>((resolve, reject) => {
            const timer = setTimeout(() => {
                this.pendingDescriptions.delete(requestId);
                reject(new ComposePreviewTimeoutError(`Preview plugin description ${requestId} timed out`));
            }, this.requestTimeoutMs);
            this.pendingDescriptions.set(requestId, { componentId, resolve, reject, timer });
        });
        const envelope: PreviewDescribeEnvelope = {
            type: PREVIEW_MESSAGE_TYPES.describe,
            protocolVersion: PREVIEW_PROTOCOL_VERSION,
            requestId,
            componentId,
            ...(storyId !== undefined ? { storyId } : {}),
        };
        this.targetWindow.postMessage(envelope, this.targetOrigin);

        return { requestId, result };
    }

    reload(): void {
        this.latestRenderId = undefined;
        if (this.disposed) return;
        this.rejectPending(new ComposePreviewReloadedError('Preview plugin iframe reloaded'));
        this.rejectPendingDescriptions(new ComposePreviewReloadedError('Preview plugin iframe reloaded'));
        this.resetReady();
    }

    dispose(): void {
        if (this.disposed) return;
        this.disposed = true;
        this.hostWindow.removeEventListener('message', this.handleMessage);
        this.exampleListeners.clear();
        this.latestRenderId = undefined;
        clearTimeout(this.readyTimer);
        const error = new ComposePreviewDisposedError('Preview plugin session is disposed');
        if (!this.isReady) this.rejectReady(error);
        this.rejectPending(error);
        this.rejectPendingDescriptions(error);
    }

    private resetReady(): void {
        clearTimeout(this.readyTimer);
        this.isReady = false;
        this.readyPromise = new Promise((resolve, reject) => {
            this.resolveReady = resolve;
            this.rejectReady = reject;
        });
        void this.readyPromise.catch(() => undefined);
        this.readyTimer = setTimeout(
            () => this.rejectReady(new ComposePreviewTimeoutError('Preview plugin ready timed out')),
            this.timeoutMs,
        );
    }

    private rejectPending(error: Error): void {
        for (const pending of this.pending.values()) {
            clearTimeout(pending.timer);
            pending.reject(error);
        }
        this.pending.clear();
    }

    private rejectPendingDescriptions(error: Error): void {
        for (const pending of this.pendingDescriptions.values()) {
            clearTimeout(pending.timer);
            pending.reject(error);
        }
        this.pendingDescriptions.clear();
    }

    private handleMessage = (event: MessageEvent): void => {
        if (this.disposed || event.source !== this.targetWindow || event.origin !== this.targetOrigin) return;
        if (!event.data || typeof event.data !== 'object') return;

        if (
            event.data.type === PREVIEW_MESSAGE_TYPES.ready &&
            event.data.protocolVersion === PREVIEW_PROTOCOL_VERSION
        ) {
            clearTimeout(this.readyTimer);
            this.isReady = true;
            this.resolveReady();
            return;
        }

        if (event.data.protocolVersion !== undefined && event.data.protocolVersion !== PREVIEW_PROTOCOL_VERSION) {
            return;
        }

        if (event.data.type === PREVIEW_MESSAGE_TYPES.description) {
            this.handleDescription(event.data as PreviewDescriptionEnvelope);
            return;
        }
        if (event.data.type === PREVIEW_MESSAGE_TYPES.exampleChanged) {
            if (event.data.protocolVersion !== PREVIEW_PROTOCOL_VERSION) return;
            const { requestId, props } = event.data;
            if (requestId !== this.latestRenderId || !props || typeof props !== 'object' || Array.isArray(props))
                return;
            if (
                !Object.values(props).every(
                    (value) =>
                        typeof value === 'string' ||
                        typeof value === 'boolean' ||
                        (typeof value === 'number' && Number.isFinite(value)),
                )
            )
                return;
            this.exampleListeners.forEach((listener) => listener({ requestId, props }));
            return;
        }
        if (event.data.type !== PREVIEW_MESSAGE_TYPES.result) return;

        const envelope = event.data as PreviewResultEnvelope;
        const requestId = envelope.requestId ?? envelope.result?.requestId;
        if (typeof requestId !== 'string') return;
        const pending = this.pending.get(requestId);
        if (!pending || !envelope.result || typeof envelope.result.type !== 'string') return;

        clearTimeout(pending.timer);
        this.pending.delete(requestId);
        if (envelope.result.type === 'success') {
            pending.resolve(envelope.result);
        } else {
            pending.reject(new ComposePreviewResultError(envelope.result.message, envelope.result));
        }
    };

    private handleDescription(envelope: PreviewDescriptionEnvelope): void {
        const requestId = envelope.requestId ?? envelope.result?.requestId;
        if (typeof requestId !== 'string') return;
        const pending = this.pendingDescriptions.get(requestId);
        if (!pending || !envelope.result || typeof envelope.result.type !== 'string') return;

        if (envelope.result.type === 'failure') {
            clearTimeout(pending.timer);
            this.pendingDescriptions.delete(requestId);
            pending.reject(new ComposePreviewResultError(envelope.result.message, envelope.result as PreviewResult));
            return;
        }

        const error = validateDescription(envelope.result, pending.componentId);
        clearTimeout(pending.timer);
        this.pendingDescriptions.delete(requestId);
        if (error) {
            pending.reject(new ComposePreviewError(error));
        } else {
            pending.resolve(envelope.result.description);
        }
    }
}

/** Один реестр определяет поддерживаемые скалярные типы и проверяет их значения по протоколу. */
const defaultValueValidators = new Map<string, (value: unknown) => boolean>([
    ['string', (value) => typeof value === 'string'],
    ['boolean', (value) => typeof value === 'boolean'],
    ['int', Number.isInteger],
    ['float', (value) => typeof value === 'number'],
]);

const validateDescription = (
    result: Extract<PreviewComponentDescriptionResult, { type: 'success' }>,
    componentId: string,
): string | undefined => {
    const description = result.description;
    if (!description || description.protocolVersion !== PREVIEW_PROTOCOL_VERSION) {
        return 'Preview plugin returned an incompatible component description';
    }
    if (
        description.componentId !== componentId ||
        !description.storyId.trim() ||
        !Array.isArray(description.properties)
    ) {
        return 'Preview plugin returned a malformed component description';
    }
    if (description.stories !== undefined) {
        if (
            !Array.isArray(description.stories) ||
            !description.stories.every(
                (story) =>
                    story &&
                    typeof story.id === 'string' &&
                    story.id.trim() !== '' &&
                    typeof story.name === 'string' &&
                    story.name.trim() !== '',
            )
        ) {
            return 'Preview plugin returned malformed component stories';
        }
    }
    if (
        description.relatedComponents !== undefined &&
        (!Array.isArray(description.relatedComponents) ||
            !description.relatedComponents.every((name) => typeof name === 'string' && name.trim() !== ''))
    ) {
        return 'Preview plugin returned malformed related components';
    }
    const names = new Set<string>();
    for (const property of description.properties) {
        if (!property || typeof property.name !== 'string' || !property.name.trim() || names.has(property.name)) {
            return 'Preview plugin returned a malformed component description';
        }
        names.add(property.name);
        if (property.name === 'variant' || property.name === 'appearance') {
            return `Preview plugin description contains forbidden property ${property.name}`;
        }
        const validateDefault = defaultValueValidators.get(property.type);
        if (validateDefault && !validateDefault(property.defaultValue)) {
            return `Preview plugin property ${property.name} has an incompatible default value`;
        }
        if (property.type === 'singleChoice') {
            if (
                !Array.isArray(property.variants) ||
                property.variants.length === 0 ||
                !property.variants.every((variant) => typeof variant === 'string') ||
                !property.variants.includes(property.defaultValue)
            ) {
                return `Preview plugin property ${property.name} has incompatible variants`;
            }
        } else if (!defaultValueValidators.has(property.type)) {
            return `Preview plugin property ${property.name} has unsupported type`;
        }
    }
    return undefined;
};
