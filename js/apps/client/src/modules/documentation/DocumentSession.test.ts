import { describe, expect, it, vi } from 'vitest';
import { DocumentSession } from './DocumentSession';
import { DocumentError, type DesignDocument, type DocumentRepository } from './documentRepository';
import { mergeDocument, mergedText } from './mergeDocument';

const original = 'A\n\nB\n\nC\n';
const doc = (content = original, editToken = 'token-0', extra: Partial<DesignDocument> = {}): DesignDocument => ({
    documentId: 'document',
    versionId: 'draft',
    editToken,
    content,
    name: 'design.md',
    readOnly: false,
    updatedAt: '',
    updatedBy: '',
    ...extra,
});
const deferred = <T>() => {
    let resolve!: (value: T) => void;
    let reject!: (error: unknown) => void;
    const promise = new Promise<T>((yes, no) => {
        resolve = yes;
        reject = no;
    });
    return { promise, resolve, reject };
};
const conflict = () => new DocumentError('DOCUMENT_EDIT_CONFLICT', 'conflict');
const fixture = async () => {
    const repo = {
        read: vi.fn(async () => doc() as DesignDocument | null),
        draftId: vi.fn(async () => 'draft'),
        create: vi.fn(async () => ({ document: doc(), created: true })),
        save: vi.fn(async (content: string, _token: string, _key: string) => doc(content, 'next')),
    } satisfies DocumentRepository;
    let key = 0;
    const session = new DocumentSession(repo, () => `key-${++key}`);
    await session.load();
    return { repo, session };
};
describe('построчное слияние документа', () => {
    it('сохраняет независимые правки, пустые строки и завершающий перевод строки', () => {
        expect(
            mergedText(mergeDocument(original, original.replace('A', 'mine'), original.replace('C', 'remote'))),
        ).toBe('mine\n\nB\n\nremote\n');
        expect(mergedText(mergeDocument('A\r\n', 'A\n', 'A\r\n'))).toBe('A\n');
    });
    it('не дублирует одинаковую вставку и допускает конфликт соседних строк таблицы', () => {
        expect(mergedText(mergeDocument('A', 'A\nB', 'A\nB'))).toBe('A\nB');
        expect(mergedText(mergeDocument('A\nB', 'a\nB', 'A\nb'))).toBeNull();
    });
});
describe('состояние документа', () => {
    it('автоматически сохраняет независимое слияние один раз с новым токеном и ключом', async () => {
        const { session, repo } = await fixture();
        session.edit(original.replace('A', 'mine'));
        repo.save.mockRejectedValueOnce(conflict());
        repo.read.mockResolvedValue(doc(original.replace('C', 'remote'), 'remote-token'));
        await session.save();
        expect(repo.save).toHaveBeenNthCalledWith(2, 'mine\n\nB\n\nremote\n', 'remote-token', 'key-2');
        expect(session.dirty).toBe(false);
        expect(session.snapshot().notice).toContain('объединены');
    });
    it('поздний L2 остаётся несохранённым после успешного сохранения L1', async () => {
        const { session, repo } = await fixture();
        const pending = deferred<DesignDocument>();
        repo.save.mockReturnValueOnce(pending.promise);
        const l1 = original.replace('A', 'one');
        session.edit(l1);
        const saving = session.save();
        session.edit(l1.replace('C', 'late'));
        pending.resolve(doc(l1, 'saved'));
        await saving;
        expect(repo.save).toHaveBeenCalledTimes(1);
        expect(session.snapshot().content).toContain('late');
        expect(session.dirty).toBe(true);
    });
    it('автоповтор после конфликта отправляет L1, но не введённый позднее L2', async () => {
        const { session, repo } = await fixture();
        const pending = deferred<DesignDocument>();
        repo.save.mockReturnValueOnce(pending.promise);
        const l1 = original.replace('A', 'one');
        session.edit(l1);
        const saving = session.save();
        session.edit(l1.replace('C', 'late'));
        repo.read.mockResolvedValue(doc(original.replace('B', 'remote'), 'remote'));
        pending.reject(conflict());
        await saving;
        expect(repo.save.mock.calls[1][0]).toBe('one\n\nremote\n\nC\n');
        expect(session.snapshot().content).toBe('one\n\nremote\n\nlate\n');
        expect(session.dirty).toBe(true);
    });
    it('разрешение конфликта сохраняет результат с прочитанным серверным токеном', async () => {
        const { session, repo } = await fixture();
        session.edit('mine');
        repo.save.mockRejectedValueOnce(conflict());
        repo.read.mockResolvedValue(doc('remote', 'remote'));
        await session.save();
        expect(session.snapshot().dialog?.purpose).toBe('save');
        await session.resolve('resolved');
        expect(repo.save).toHaveBeenLastCalledWith('resolved', 'remote', 'key-2');
        expect(session.snapshot().content).toBe('resolved');
    });
    it('публикация между 409 и GET требует явного переноса, а не только нового токена', async () => {
        const { session, repo } = await fixture();
        session.edit(original.replace('A', 'mine'));
        repo.save.mockRejectedValueOnce(conflict());
        repo.read.mockResolvedValue(doc(original, 'new-token', { versionId: 'next-draft' }));
        await session.save();
        expect(session.snapshot().move).toBeDefined();
        expect(repo.save).toHaveBeenCalledTimes(1);
        await session.transfer();
        expect(repo.save).toHaveBeenCalledTimes(2);
    });
    it('новый documentId и отсутствие файла останавливают автоповтор', async () => {
        for (const remote of [null, doc(original, 'recreated', { documentId: 'replacement' })]) {
            const { session, repo } = await fixture();
            session.edit('local');
            repo.save.mockRejectedValueOnce(conflict());
            repo.read.mockResolvedValue(remote);
            await session.save();
            expect(session.snapshot().move).toBeDefined();
            expect(repo.save).toHaveBeenCalledTimes(1);
            expect(repo.create).not.toHaveBeenCalled();
            session.cancelDialog();
            expect(session.snapshot().content).toBe('local');
        }
    });
    it('повторная гонка не запускает бесконечные сохранения', async () => {
        const { session, repo } = await fixture();
        session.edit(original.replace('A', 'mine'));
        repo.save.mockRejectedValue(conflict());
        repo.read.mockResolvedValue(doc(original.replace('C', 'remote'), 'remote'));
        await session.save();
        expect(repo.save).toHaveBeenCalledTimes(2);
        expect(session.snapshot().dialog).toBeDefined();
    });
    it('сетевой повтор сохраняет прежний снимок, токен и ключ', async () => {
        const { session, repo } = await fixture();
        session.edit('L1');
        repo.save.mockRejectedValueOnce(new DocumentError('OUTCOME_UNKNOWN', 'network', true));
        await session.save();
        session.edit('L2');
        await session.retry();
        expect(repo.save.mock.calls[1]).toEqual(repo.save.mock.calls[0]);
        expect(session.snapshot().content).toBe('L2');
        expect(session.dirty).toBe(true);
    });
    it('грязный редактор не заменяет основу при SSE', async () => {
        const { session, repo } = await fixture();
        session.edit('local');
        repo.read.mockResolvedValue(doc('remote', 'remote-token'));
        await session.refresh();
        expect(repo.read).toHaveBeenCalledTimes(2);
        expect(session.snapshot().base?.content).toBe(original);
        expect(session.snapshot().serverChanged).toBe(true);
    });
    it('ответ фонового чтения не затирает введённый во время запроса текст', async () => {
        const { session, repo } = await fixture();
        const reading = deferred<DesignDocument | null>();
        repo.read.mockReturnValueOnce(reading.promise);
        const refreshing = session.refresh();
        session.edit('local');
        reading.resolve(doc('remote'));
        await refreshing;
        expect(session.snapshot().content).toBe('local');
        expect(session.snapshot().base?.content).toBe(original);
    });
    it('перенос позднего ввода после ручного результата не пишет на сервер', async () => {
        const { session, repo } = await fixture();
        const pending = deferred<DesignDocument>();
        repo.save.mockReturnValueOnce(pending.promise);
        session.edit('mine');
        const saving = session.save();
        session.edit('late');
        repo.read.mockResolvedValue(doc('remote', 'remote'));
        pending.reject(conflict());
        await saving;
        await session.resolve('chosen');
        expect(session.snapshot().dialog?.purpose).toBe('local');
        const calls = repo.save.mock.calls.length;
        await session.resolve('late and chosen');
        expect(repo.save).toHaveBeenCalledTimes(calls);
        expect(session.dirty).toBe(true);
    });
    it('закрытый редактор не выполняет скрытую запись после конфликта', async () => {
        const { session, repo } = await fixture();
        const pending = deferred<DesignDocument>();
        repo.save.mockReturnValueOnce(pending.promise);
        session.edit('local');
        const saving = session.save();
        session.dispose();
        pending.reject(conflict());
        await saving;
        expect(repo.save).toHaveBeenCalledTimes(1);
    });
});

it('повтор создания при переносе использует прежний ключ после неопределённого исхода', async () => {
    const { session, repo } = await fixture();
    session.edit(original.replace('A', 'mine'));
    repo.save.mockRejectedValueOnce(conflict());
    repo.read.mockResolvedValue(null);
    await session.save();
    repo.create.mockRejectedValueOnce(new DocumentError('OUTCOME_UNKNOWN', 'network', true));
    await session.transfer();
    expect(session.snapshot().retry).toBe(true);
    const call = repo.create.mock.calls[0];
    await session.retry();
    expect(repo.create.mock.calls[1]).toEqual(call);
});

it('отмена позднего слияния не позволяет затереть независимую серверную правку', async () => {
    const { session, repo } = await fixture();
    const first = deferred<DesignDocument>();
    const submitted = original.replace('A', 'submitted');
    repo.save.mockReturnValueOnce(first.promise);
    session.edit(submitted);
    const saving = session.save();
    session.edit(submitted.replace('B', 'late'));
    repo.read.mockResolvedValue(doc(original.replace('B', 'remote').replace('C', 'FOREIGN'), 'remote'));
    first.reject(conflict());
    await saving;
    expect(session.snapshot().dialog?.purpose).toBe('local');
    const calls = repo.save.mock.calls.length;
    session.cancelDialog();
    await session.save();
    expect(repo.save).toHaveBeenCalledTimes(calls);
    expect(session.snapshot().dialog?.purpose).toBe('local');
    expect(JSON.stringify(session.snapshot().dialog?.fragments)).toContain('FOREIGN');
    await session.resolve(submitted.replace('B', 'late').replace('C', 'FOREIGN'));
    expect(repo.save).toHaveBeenCalledTimes(calls);
    await session.save();
    expect(repo.save.mock.calls.at(-1)?.[0]).toContain('FOREIGN');
});

it.each(['validation', 'reread'])('сохраняет ручной результат после ошибки %s', async (failure) => {
    const { session, repo } = await fixture();
    session.edit('mine');
    repo.save.mockRejectedValueOnce(conflict());
    repo.read.mockResolvedValue(doc('remote', 'remote'));
    await session.save();
    if (failure === 'validation') repo.save.mockRejectedValueOnce(new DocumentError('DOCUMENT_TOO_LARGE', 'too large'));
    else {
        repo.save.mockRejectedValueOnce(conflict());
        repo.read.mockRejectedValueOnce(new Error('read unavailable'));
    }
    await session.resolve('manual result that must survive');
    expect(session.snapshot().dialog?.purpose).toBe('save');
    expect(JSON.stringify(session.snapshot().dialog?.fragments)).toContain('manual result that must survive');
    expect(session.snapshot().error).toBeTruthy();
});

it('согласие на создание отсутствующего документа привязано к конкретному черновику', async () => {
    const { session, repo } = await fixture();
    session.edit('mine');
    repo.save.mockRejectedValueOnce(conflict());
    repo.read.mockResolvedValue(null);
    repo.draftId.mockResolvedValueOnce('B').mockResolvedValue('C');
    await session.save();
    expect(session.snapshot().move?.draftId).toBe('B');
    await session.transfer();
    expect(repo.create).not.toHaveBeenCalled();
    expect(session.snapshot().move?.draftId).toBe('C');
    await session.transfer();
    expect(repo.create.mock.calls[0]).toEqual(['C', expect.any(String)]);
});

it('старый фоновый ответ не заменяет успешно сохранённый документ', async () => {
    const { session, repo } = await fixture();
    const reading = deferred<DesignDocument | null>();
    repo.read.mockReturnValueOnce(reading.promise);
    const refreshing = session.refresh();
    session.edit('new saved source');
    await session.save();
    reading.resolve(doc());
    await refreshing;
    expect(session.snapshot().base?.editToken).toBe('next');
    expect(session.snapshot().content).toBe('new saved source');
});

it('два фоновых ответа применяются только в порядке актуальности запросов', async () => {
    const { session, repo } = await fixture();
    const older = deferred<DesignDocument | null>();
    const newer = deferred<DesignDocument | null>();
    repo.read.mockReturnValueOnce(older.promise).mockReturnValueOnce(newer.promise);
    const first = session.refresh();
    const second = session.refresh();
    newer.resolve(doc('newer', 'newer'));
    await second;
    older.resolve(doc('older', 'older'));
    await first;
    expect(session.snapshot().base?.editToken).toBe('newer');
    expect(session.snapshot().content).toBe('newer');
});

it.each([false, true])('конкурентное создание требует нового согласия, replay=%s', async (replay) => {
    const { session, repo } = await fixture();
    session.edit(original.replace('A', 'mine'));
    repo.save.mockRejectedValueOnce(conflict());
    repo.read.mockResolvedValue(null);
    await session.save();
    const appeared = doc(original.replace('C', 'foreign'), 'new-token', { documentId: 'concurrent-document' });
    if (replay) repo.create.mockRejectedValueOnce(new DocumentError('OUTCOME_UNKNOWN', 'network', true));
    repo.create.mockResolvedValue({ document: appeared, created: false });
    await session.transfer();
    if (replay) {
        await session.transfer();
        expect(repo.create.mock.calls[0]).toEqual(repo.create.mock.calls[1]);
    }
    expect(repo.save).toHaveBeenCalledTimes(1);
    expect(session.snapshot().move?.reason).toBe('identity');
    expect(session.snapshot().move?.remote?.documentId).toBe('concurrent-document');
    repo.read.mockResolvedValue(appeared);
    await session.transfer();
    expect(repo.save).toHaveBeenCalledTimes(2);
    expect(repo.save.mock.calls[1][0]).toContain('foreign');
});

it('DRAFT_STALE немедленно предлагает перенос без предварительного GET', async () => {
    const { session, repo } = await fixture();
    session.edit('mine');
    repo.save.mockRejectedValueOnce(new DocumentError('DRAFT_STALE', 'published', false, 'B'));
    repo.read.mockRejectedValue(new Error('read unavailable'));
    await session.save();
    expect(repo.read).toHaveBeenCalledTimes(1);
    expect(session.snapshot().move).toMatchObject({ reason: 'boundary', draftId: 'B' });
    await session.transfer();
    expect(repo.read).toHaveBeenCalledTimes(2);
    expect(session.snapshot().move?.draftId).toBe('B');
    expect(session.snapshot().content).toBe('mine');
});

it('смена границы после DRAFT_STALE требует повторного согласия', async () => {
    const { session, repo } = await fixture();
    session.edit('mine');
    repo.save.mockRejectedValueOnce(new DocumentError('DRAFT_STALE', 'published', false, 'B'));
    repo.read.mockResolvedValue(doc(original, 'C-token', { versionId: 'C' }));
    await session.save();
    await session.transfer();
    expect(repo.save).toHaveBeenCalledTimes(1);
    expect(session.snapshot().move?.draftId).toBe('C');
    await session.transfer();
    expect(repo.save).toHaveBeenCalledTimes(2);
});

it.each([false, true])('уведомление во время PUT сохраняется, поздний ввод=%s', async (late) => {
    const { session, repo } = await fixture();
    const pending = deferred<DesignDocument>();
    repo.save.mockReturnValueOnce(pending.promise);
    session.edit('saved A');
    const saving = session.save();
    if (late) session.edit('saved A\nlate');
    repo.read.mockResolvedValue(doc('newer B', 'B-token'));
    await session.refresh();
    pending.resolve(doc('saved A', 'A-token'));
    await saving;
    if (late) {
        expect(session.snapshot().content).toBe('saved A\nlate');
        expect(session.snapshot().serverChanged).toBe(true);
        expect(repo.read).toHaveBeenCalledTimes(2);
    } else {
        expect(session.snapshot().content).toBe('newer B');
        expect(session.snapshot().base?.editToken).toBe('B-token');
    }
});

it('отложенное уведомление обрабатывается после точного повтора неопределённой записи', async () => {
    const { session, repo } = await fixture();
    const pending = deferred<DesignDocument>();
    repo.save.mockReturnValueOnce(pending.promise);
    session.edit('saved A');
    const saving = session.save();
    await session.refresh();
    pending.reject(new DocumentError('OUTCOME_UNKNOWN', 'network', true));
    await saving;
    repo.read.mockResolvedValue(doc('newer B', 'B-token'));
    repo.save.mockResolvedValueOnce(doc('saved A', 'A-token'));
    await session.retry();
    expect(repo.save.mock.calls[0]).toEqual(repo.save.mock.calls[1]);
    expect(session.snapshot().content).toBe('newer B');
});

it('возврат локального текста к основе разрешает отложенное фоновое чтение', async () => {
    const { session, repo } = await fixture();
    session.edit('dirty');
    repo.read.mockResolvedValue(doc('newer B', 'B-token'));
    await session.refresh();
    session.edit(original);
    await Promise.resolve();
    expect(session.snapshot().content).toBe('newer B');
    expect(repo.save).not.toHaveBeenCalled();
});

it('уведомление во время создания перечитывается после подтверждения POST', async () => {
    const pending = deferred<{ document: DesignDocument; created: boolean }>();
    const repo = {
        read: vi.fn(async () => null as DesignDocument | null),
        draftId: vi.fn(async () => 'draft'),
        create: vi.fn(() => pending.promise),
        save: vi.fn(async (content: string) => doc(content)),
    } satisfies DocumentRepository;
    const session = new DocumentSession(repo, () => 'create-key');
    await session.load();
    const creating = session.create('draft');
    repo.read.mockResolvedValue(doc('newer created source', 'newer-token'));
    await session.refresh();
    pending.resolve({ document: doc('initial template', 'created-token'), created: true });
    await creating;
    expect(session.snapshot().content).toBe('newer created source');
    expect(session.snapshot().base?.editToken).toBe('newer-token');
    expect(repo.save).not.toHaveBeenCalled();
});

it('DRAFT_STALE при пересоздании также предлагает перенос до чтения новой границы', async () => {
    const { session, repo } = await fixture();
    session.edit('mine');
    repo.save.mockRejectedValueOnce(conflict());
    repo.read.mockResolvedValue(null);
    await session.save();
    repo.create.mockRejectedValueOnce(new DocumentError('DRAFT_STALE', 'published', false, 'new-draft'));
    await session.transfer();
    expect(session.snapshot().move).toMatchObject({ reason: 'boundary', draftId: 'new-draft' });
    expect(repo.read).toHaveBeenCalledTimes(3);
    expect(session.snapshot().content).toBe('mine');
});

it.each([true, false])('отмена переноса отзывает согласие на PUT после replay POST, created=%s', async (created) => {
    const { session, repo } = await fixture();
    session.edit(original.replace('A', 'mine'));
    repo.save.mockRejectedValueOnce(conflict());
    repo.read.mockResolvedValue(null);
    await session.save();
    const appeared = doc(original, 'created-token', { documentId: 'new-document' });
    repo.create.mockRejectedValueOnce(new DocumentError('OUTCOME_UNKNOWN', 'network', true));
    repo.create.mockResolvedValue({ document: appeared, created });
    await session.transfer();
    const request = repo.create.mock.calls[0];
    session.cancelDialog();
    session.edit(original.replace('A', 'late mine'));
    await session.save();
    expect(repo.create.mock.calls[1]).toEqual(request);
    expect(repo.save).toHaveBeenCalledTimes(1);
    expect(session.snapshot().content).toContain('late mine');
    expect(session.snapshot().move?.remote?.documentId).toBe('new-document');
    repo.read.mockResolvedValue(appeared);
    await session.transfer();
    expect(repo.save).toHaveBeenCalledTimes(2);
    expect(session.snapshot().content).toContain('late mine');
    expect(session.dirty).toBe(true);
});

it('отмена неопределённого создания сохраняет ручной результат до нового согласия', async () => {
    const { session, repo } = await fixture();
    session.edit('mine');
    repo.save.mockRejectedValueOnce(conflict());
    repo.read.mockResolvedValue(doc('remote', 'remote'));
    await session.save();
    repo.save.mockRejectedValueOnce(conflict());
    repo.read.mockResolvedValue(null);
    await session.resolve('manual result');
    repo.create.mockRejectedValueOnce(new DocumentError('OUTCOME_UNKNOWN', 'network', true));
    await session.transfer();
    session.cancelDialog();
    expect(session.snapshot().dialog).toBeUndefined();
    await session.retry();
    expect(repo.save).toHaveBeenCalledTimes(2);
    expect(session.snapshot().move?.context.submitted).toBe('manual result');
});

it('продолжение переноса старого поколения не создаёт документ после dispose/activate', async () => {
    const { session, repo } = await fixture();
    session.edit('mine');
    repo.save.mockRejectedValueOnce(conflict());
    repo.read.mockResolvedValue(null);
    await session.save();
    const boundary = deferred<string>();
    repo.draftId.mockReturnValueOnce(boundary.promise);
    const transferring = session.transfer();
    await Promise.resolve();
    session.dispose();
    session.activate();
    boundary.resolve('draft');
    await transferring;
    expect(repo.create).not.toHaveBeenCalled();
});

it('отмена редактирования снимает неопределённую запись без её повторения и читает сервер', async () => {
    const { session, repo } = await fixture();
    session.edit('local');
    repo.save.mockRejectedValueOnce(new DocumentError('OUTCOME_UNKNOWN', 'network', true));
    await session.save();
    repo.read.mockResolvedValue(doc('actual server', 'actual'));
    await session.discard();
    expect(session.dirty).toBe(false);
    expect(session.snapshot().content).toBe('actual server');
    await session.save();
    expect(repo.save).toHaveBeenCalledTimes(1);
});

it('повторные уведомления и техническая редакция без изменения текста не дают предупреждения', async () => {
    const { session, repo } = await fixture();
    session.edit('local');
    repo.read.mockResolvedValue(doc(original, 'new-technical-token'));
    await session.refresh();
    await session.refresh();
    expect(session.snapshot().serverChanged).toBe(false);
    expect(session.snapshot().content).toBe('local');
    expect(session.snapshot().base?.content).toBe(original);
});

it.each([false, true])('собственный PUT и его повторы не дают предупреждения, поздний ввод=%s', async (late) => {
    const { session, repo } = await fixture();
    const pending = deferred<DesignDocument>();
    repo.save.mockReturnValueOnce(pending.promise);
    session.edit('saved');
    const saving = session.save();
    if (late) session.edit('saved\nlate');
    await session.refresh();
    await session.refresh();
    expect(session.snapshot().serverChanged).not.toBe(true);
    expect(repo.read).toHaveBeenCalledTimes(1);
    repo.read.mockResolvedValue(doc('saved', 'own-token'));
    pending.resolve(doc('saved', 'own-token'));
    await saving;
    expect(repo.read).toHaveBeenCalledTimes(2);
    await session.refresh();
    expect(session.snapshot().serverChanged).toBe(false);
    expect(session.snapshot().content).toBe(late ? 'saved\nlate' : 'saved');
    expect(session.snapshot().base?.editToken).toBe('own-token');
});

it('ошибки чтения и сохранения не выдаются за чужое изменение', async () => {
    const { session, repo } = await fixture();
    session.edit('local');
    repo.read.mockRejectedValueOnce(new Error('offline'));
    await session.refresh();
    expect(session.snapshot().serverChanged).not.toBe(true);
    repo.save.mockRejectedValueOnce(new DocumentError('FORBIDDEN', 'forbidden'));
    await session.save();
    expect(session.snapshot().serverChanged).not.toBe(true);
    expect(session.snapshot().content).toBe('local');
    expect(session.snapshot().error).toBe('forbidden');
});

it('подтверждённое изменение исчезает из предупреждения при возврате серверного текста', async () => {
    const { session, repo } = await fixture();
    session.edit('local');
    repo.read.mockResolvedValue(doc('foreign', 'foreign-token'));
    await session.refresh();
    expect(session.snapshot().serverChanged).toBe(true);
    repo.read.mockResolvedValue(doc(original, 'reverted-token'));
    await session.refresh();
    expect(session.snapshot().serverChanged).toBe(false);
    expect(session.snapshot().content).toBe('local');
});

it.each([
    null,
    doc(original, 'same-text', { documentId: 'replacement' }),
    doc(original, 'published-token', { versionId: 'published', readOnly: true, editToken: null }),
])('подтверждённое удаление или смена границы предупреждает без потери ввода: %j', async (remote) => {
    const { session, repo } = await fixture();
    session.edit('local');
    repo.read.mockResolvedValue(remote);
    await session.refresh();
    expect(session.snapshot().serverChanged).toBe(true);
    expect(session.snapshot().content).toBe('local');
    expect(session.snapshot().base?.documentId).toBe('document');
});
