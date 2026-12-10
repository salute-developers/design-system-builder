import { documentError, type DesignDocument, type DocumentRepository } from './documentRepository';
import { mergeDocument, mergedText, normalizeMarkdown, type MergeFragment } from './mergeDocument';

interface SaveContext {
    base: DesignDocument;
    submitted: string;
    root: string;
    key: string;
    attempts: number;
    manual?: boolean;
}
type Pending =
    | { kind: 'save'; context: SaveContext }
    | { kind: 'create'; draftId: string; key: string; transfer?: SaveContext; confirmTransfer?: boolean };
export interface DocumentDialog {
    purpose: 'save' | 'local';
    fragments: MergeFragment[];
    remote: DesignDocument;
    root: string;
}
export interface DocumentState {
    base: DesignDocument | null;
    content: string;
    loading: boolean;
    saving: boolean;
    error?: string;
    notice?: string;
    serverChanged?: boolean;
    dialog?: DocumentDialog;
    move?: {
        remote?: DesignDocument | null;
        context: SaveContext;
        draftId?: string;
        reason: 'boundary' | 'missing' | 'identity';
    };
    retry?: boolean;
}
const sameIdentity = (left: DesignDocument, right: DesignDocument) =>
    left.documentId === right.documentId && left.versionId === right.versionId;

const sameDocument = (left: DesignDocument | null, right: DesignDocument | null) => {
    if (!left || !right) return left === right;
    return sameIdentity(left, right) && left.content === right.content && left.readOnly === right.readOnly;
};

/** Отправленный снимок неизменяем; поздний ввод переносится отдельно и никогда не отправляется скрыто. */
export class DocumentSession {
    private state: DocumentState = { base: null, content: '', loading: true, saving: false };
    private listeners = new Set<() => void>();
    private pending?: Pending;
    private alive = true;
    private generation = 0;
    private readId = 0;
    // Событие означает необходимость сверки, а не подтверждённое изменение документа.
    private refreshPending = false;
    private localRoot?: string;
    private creationDraftId?: string;
    private readonly repository: DocumentRepository;
    private readonly newKey: () => string;
    constructor(repository: DocumentRepository, newKey = () => crypto.randomUUID() as string) {
        this.repository = repository;
        this.newKey = newKey;
    }
    snapshot = () => this.state;
    subscribe = (listener: () => void) => {
        this.listeners.add(listener);
        return () => {
            this.listeners.delete(listener);
        };
    };
    get dirty() {
        return (
            this.state.content !== (this.state.base?.content ?? '') ||
            [this.pending, this.state.dialog, this.state.move, this.localRoot !== undefined].some(Boolean)
        );
    }
    private update(patch: Partial<DocumentState>) {
        if (!this.alive) return;
        this.state = { ...this.state, ...patch };
        this.listeners.forEach((listener) => listener());
    }
    edit(content: string) {
        this.update({ content: normalizeMarkdown(content) });
        if (this.state.serverChanged && !this.dirty && !this.state.saving) void this.refresh();
    }
    activate() {
        this.alive = true;
    }
    dispose() {
        this.alive = false;
        this.generation++;
        this.listeners.clear();
    }
    private isActive(generation: number) {
        return this.alive && generation === this.generation;
    }
    private isCurrent(generation: number, readId: number) {
        return this.isActive(generation) && readId === this.readId;
    }
    async load(draftId?: string) {
        this.creationDraftId ??= draftId;
        const generation = this.generation;
        const readId = ++this.readId;
        try {
            const base = await this.repository.read();
            if (!this.isCurrent(generation, readId)) return;
            this.update({ base, content: base?.content ?? '', loading: false, error: undefined, serverChanged: false });
            await this.refreshIfReady();
        } catch (error) {
            if (!this.isCurrent(generation, readId)) return;
            this.update({ loading: false, error: documentError(error).message });
        }
    }
    private async refreshIfReady() {
        if (this.refreshPending && !this.state.saving && !this.state.loading && !this.pending) await this.refresh();
    }
    async refresh() {
        if (!this.alive) return;
        if (this.state.saving || this.state.loading || this.pending) {
            this.refreshPending = true;
            return;
        }
        this.refreshPending = false;
        const generation = this.generation;
        const readId = ++this.readId;
        const startingBase = this.state.base;
        const current = () => this.isCurrent(generation, readId) && this.state.base === startingBase;
        try {
            const base = await this.repository.read();
            if (!current()) return;
            if (this.state.saving || this.pending) {
                this.refreshPending = true;
                return;
            }
            if (this.dirty) {
                this.update({ serverChanged: !sameDocument(startingBase, base) });
                return;
            }
            this.update({ base, content: base?.content ?? '', serverChanged: false });
        } catch {
            // Ошибка чтения не доказывает изменение на сервере; подтверждённый флаг сохраняем.
        }
    }
    async discard() {
        if (this.state.saving) return;
        ++this.readId;
        this.pending = undefined;
        this.localRoot = undefined;
        this.update({
            content: this.state.base?.content ?? '',
            error: undefined,
            notice: undefined,
            dialog: undefined,
            move: undefined,
            retry: false,
            serverChanged: false,
        });
        await this.refresh();
    }
    async create(draftId: string) {
        if (this.state.saving) return;
        if (this.pending) {
            await this.retry();
            return;
        }
        this.pending = { kind: 'create', draftId: this.creationDraftId ?? draftId, key: this.newKey() };
        await this.retry();
    }
    async save() {
        if ([this.state.saving, this.state.dialog, this.state.move, this.state.base?.readOnly].some(Boolean)) return;
        if (this.localRoot !== undefined) {
            this.resumeLocalMerge();
            return;
        }
        if (this.pending) {
            await this.retry();
            return;
        }
        if (new TextEncoder().encode(this.state.content).length > 262144) {
            this.update({ error: 'Документ превышает 256 КиБ UTF-8.' });
            return;
        }
        const base = this.state.base;
        if (!base?.editToken || this.state.content === base.content) return;
        await this.send({
            base,
            submitted: this.state.content,
            root: this.state.content,
            key: this.newKey(),
            attempts: 0,
        });
    }
    async retry() {
        if (this.state.saving || !this.pending) return;
        const pending = this.pending;
        if (pending.kind === 'save') {
            await this.send(pending.context);
            return;
        }
        this.update({ saving: true, error: undefined, retry: false });
        try {
            const creation = await this.repository.create(pending.draftId, pending.key);
            const base = creation.document;
            this.pending = undefined;
            if (pending.transfer && (!creation.created || pending.confirmTransfer)) {
                this.showMove(pending.transfer, base, base.versionId, 'identity');
            } else if (pending.transfer) {
                this.update({ move: undefined });
                await this.compare({ ...pending.transfer, attempts: 0 }, base);
            } else {
                this.update({
                    base,
                    content: base.content,
                    saving: false,
                    serverChanged: false,
                    notice: 'Документ добавлен.',
                });
            }
        } catch (raw) {
            const error = documentError(raw);
            if (!error.uncertain) this.pending = undefined;
            if (error.code === 'DRAFT_STALE') this.creationDraftId = error.draftId;
            if (pending.transfer && error.code === 'DRAFT_STALE') {
                this.showMove(pending.transfer, undefined, error.draftId, 'boundary');
                return;
            }
            this.update({
                saving: false,
                retry: error.uncertain,
                error:
                    error.code === 'DRAFT_STALE'
                        ? 'Дизайн-система опубликована. Обновите страницу перед добавлением документа.'
                        : error.message,
            });
        } finally {
            await this.refreshIfReady();
        }
    }
    private async send(context: SaveContext) {
        if (!this.alive) return;
        this.pending = { kind: 'save', context };
        this.update({ saving: true, error: undefined, retry: false, dialog: undefined });
        try {
            const saved = await this.repository.save(context.submitted, context.base.editToken!, context.key);
            this.pending = undefined;
            await this.accept(saved, context.root, context.attempts > 0);
        } catch (raw) {
            const error = documentError(raw);
            if (error.uncertain) {
                this.update({ saving: false, error: error.message, retry: true });
                return;
            }
            this.pending = undefined;
            if (error.code === 'DRAFT_STALE') {
                this.showMove(context, undefined, error.draftId, 'boundary');
            } else if (error.code === 'DOCUMENT_EDIT_CONFLICT') {
                await this.reconcile(context);
            } else {
                this.failedSave(context, error.message);
            }
        } finally {
            await this.refreshIfReady();
        }
    }
    private async accept(saved: DesignDocument, root: string, merged: boolean) {
        this.refreshPending ||= !!this.state.serverChanged;
        const fragments = mergeDocument(root, this.state.content, saved.content);
        const content = this.state.content === root ? saved.content : mergedText(fragments);
        this.localRoot = content === null ? root : undefined;
        this.update({
            base: saved,
            saving: false,
            serverChanged: false,
            retry: false,
            content: content ?? this.state.content,
            notice: merged ? 'Сохранено. Изменения другого пользователя объединены.' : 'Сохранено.',
            dialog: content === null ? { purpose: 'local', fragments, remote: saved, root } : undefined,
        });
        await this.refreshIfReady();
    }
    private async reconcile(context: SaveContext) {
        try {
            const remote = await this.repository.read();
            if (!remote || !sameIdentity(context.base, remote)) {
                const draftId = remote?.versionId ?? (await this.repository.draftId());
                this.showMove(context, remote, draftId, this.moveReason(context, remote));
                return;
            }
            await this.compare(context, remote);
        } catch (error) {
            this.failedSave(context, documentError(error).message);
        }
    }
    private moveReason(context: SaveContext, remote: DesignDocument | null) {
        if (!remote) return 'missing' as const;
        return remote.versionId === context.base.versionId ? ('identity' as const) : ('boundary' as const);
    }
    private showMove(
        context: SaveContext,
        remote: DesignDocument | null | undefined,
        draftId: string | undefined,
        reason: 'boundary' | 'missing' | 'identity',
    ) {
        this.update({ saving: false, move: { context, remote, draftId, reason }, dialog: undefined, error: undefined });
    }
    private async compare(context: SaveContext, remote: DesignDocument) {
        if (!this.alive) return;
        const fragments = mergeDocument(context.base.content, context.submitted, remote.content);
        const content = mergedText(fragments);
        if (content !== null && context.attempts < 1) {
            await this.send({ ...context, base: remote, submitted: content, key: this.newKey(), attempts: 1 });
        } else {
            this.update({ saving: false, dialog: { purpose: 'save', fragments, remote, root: context.root } });
        }
    }
    private manualDialog(context: SaveContext): DocumentDialog {
        return {
            purpose: 'save',
            remote: context.base,
            root: context.root,
            fragments: [{ kind: 'text', lines: context.submitted.split('\n') }],
        };
    }
    private failedSave(context: SaveContext, error: string) {
        this.update({
            saving: false,
            error,
            dialog: context.manual ? this.manualDialog(context) : undefined,
        });
    }
    private resumeLocalMerge() {
        const base = this.state.base;
        if (!base || this.localRoot === undefined) return;
        const fragments = mergeDocument(this.localRoot, this.state.content, base.content);
        const content = mergedText(fragments);
        if (content === null) {
            this.update({ dialog: { purpose: 'local', fragments, remote: base, root: this.localRoot } });
        } else {
            this.localRoot = undefined;
            this.update({ content, notice: 'Правки перенесены в редактор и ещё не сохранены.' });
        }
    }
    cancelDialog() {
        if (this.pending?.kind === 'create') {
            this.pending.confirmTransfer = true;
            this.update({ dialog: undefined, move: undefined });
            void this.refresh();
            return;
        }
        const context = this.state.move?.context;
        if (context?.manual) {
            this.update({ move: undefined, dialog: this.manualDialog(context) });
            return;
        }
        this.update({ dialog: undefined, move: undefined });
        void this.refresh();
    }
    async resolve(content: string) {
        const dialog = this.state.dialog;
        if (!dialog || this.state.saving) return;
        if (dialog.purpose === 'local') {
            this.localRoot = undefined;
            this.update({ content, dialog: undefined, notice: 'Правки перенесены в редактор и ещё не сохранены.' });
        } else {
            await this.send({
                base: dialog.remote,
                submitted: content,
                root: dialog.root,
                manual: true,
                key: this.newKey(),
                attempts: 0,
            });
        }
    }
    async transfer() {
        const move = this.state.move;
        if (!move || this.state.saving) return;
        const generation = this.generation;
        if (this.pending?.kind === 'create') {
            await this.retry();
            return;
        }
        this.update({ saving: true });
        try {
            const remote = await this.repository.read();
            if (!this.isActive(generation)) return;
            const draftId = remote?.versionId ?? (await this.repository.draftId());
            if (!this.isActive(generation)) return;
            const expectedDocumentId =
                move.remote === undefined ? move.context.base.documentId : move.remote?.documentId;
            const expectedTarget = JSON.stringify([move.draftId, expectedDocumentId]);
            const actualTarget = JSON.stringify([draftId, remote?.documentId]);
            if (expectedTarget !== actualTarget) {
                this.update({
                    saving: false,
                    move: { ...move, remote, draftId, reason: this.moveReason(move.context, remote) },
                    error: 'Граница снова изменилась. Подтвердите перенос ещё раз.',
                });
                return;
            }
            if (!remote) {
                this.pending = { kind: 'create', draftId: move.draftId!, key: this.newKey(), transfer: move.context };
                this.update({ saving: false });
                await this.retry();
                return;
            }
            this.update({ move: undefined });
            await this.compare({ ...move.context, attempts: 0 }, remote);
        } catch (error) {
            this.update({ saving: false, error: documentError(error).message });
        }
    }
}
