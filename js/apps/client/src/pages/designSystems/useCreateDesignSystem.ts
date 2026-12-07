import { useEffect, useRef, useState, type FormEvent } from 'react';
import { authService, designSystemsApi } from '../../api';
import { createDesignSystem } from '../../modules/designSystems/application/createDesignSystem';
import { setQueryCache } from '../../shared/data/useLoad';
import { creationFeedback } from './createSystemFeedback';
import { createDraftStorage, type CreateDraft } from './createSystemDraft';
import { formControls, type CreatePhase } from './createSystemState';
import type { ComposeCoreOption } from '../../modules/designSystems/domain/designSystem';

interface Search {
    reason: string;
    releases: ComposeCoreOption[];
    cursor?: string | null;
    action: string;
    /** Релизы предыдущих страниц текущего обхода. При обновлении список собирается заново. */
    previousPages: ComposeCoreOption[];
}
const initialSearch: Search = { reason: '', releases: [], previousPages: [], action: '' };

interface FormFeedback {
    phase: CreatePhase;
    error: string;
    progress?: string;
}

export function useCreateDesignSystem(projectId: string, projectName: string, onCreated: (id: string) => void) {
    const storage = createDraftStorage(projectId, authService.getUserKey());
    const [draft, setDraft] = useState(storage.read);
    const [feedback, setFeedback] = useState<FormFeedback>(() => {
        if (!draft.attempt) return { phase: 'editing', error: '' };
        return {
            phase: 'unconfirmed',
            error: [
                `Результат создания «${draft.attempt.name}»`,
                draft.coreLabel,
                'не подтверждён. Проверьте исходную попытку.',
            ]
                .filter(Boolean)
                .join(' '),
        };
    });
    const [options, setOptions] = useState(initialSearch);
    const [choice, select] = useState('');
    const selected = options.releases.find((release) => release.id === choice) ?? options.releases[0];
    const operation = useRef<AbortController>();
    const controls = formControls[feedback.phase];

    useEffect(() => () => operation.current?.abort(), []);
    function save(value: CreateDraft) {
        storage.write(value);
        setDraft(value);
    }
    async function run(work: (signal: AbortSignal) => Promise<void>) {
        if (operation.current) return;
        const controller = new AbortController();
        operation.current = controller;
        try {
            await work(controller.signal);
        } finally {
            operation.current = undefined;
        }
    }

    function showOptions(result: Search, message: string) {
        setOptions(result);
        setFeedback({ phase: result.releases.length ? 'choosing' : 'noChoice', error: message });
    }

    async function findOptions(start: Search, signal: AbortSignal) {
        setFeedback({ phase: 'checking', error: start.reason });
        let cursor = start.cursor;
        try {
            let page;
            let checked = 0;
            while (true) {
                page = await designSystemsApi.composeCoreOptions(projectId, cursor, signal);
                signal.throwIfAborted();
                checked += 1;
                cursor = page.nextCursor;
                if (!cursor || page.releases.length) break;
                setFeedback({
                    phase: 'checking',
                    error: start.reason,
                    progress: `Проверено релизов в канале ${page.channel}: ${checked}. Проверяем следующий релиз.`,
                });
            }
            const releases = start.previousPages.concat(page.releases);
            showOptions(
                {
                    reason: start.reason,
                    releases,
                    previousPages: cursor ? releases : [],
                    cursor,
                    action: cursor ? 'Найти другие версии' : 'Обновить список версий',
                },
                releases.length
                    ? start.reason
                    : `${start.reason} В канале ${page.channel} не найдено совместимых релизов. Попросите администратора обновить стартовые стили или зарегистрировать совместимый Core.`,
            );
        } catch (failure) {
            if (signal.aborted) return;
            const problem = creationFeedback(failure, 'search');
            const retained =
                problem.recovery === 'replay' ? { ...start, cursor } : { ...initialSearch, reason: start.reason };
            showOptions({ ...retained, action: 'Повторить проверку версий' }, [start.reason, problem.text].join(' '));
        }
    }
    async function create(signal: AbortSignal) {
        let attempt = draft.attempt;
        if (attempt) {
            setFeedback({ phase: 'replaying', error: '' });
        } else {
            attempt = {
                name: draft.name.trim(),
                projectName,
                key: crypto.randomUUID(),
                composeCoreReleaseId: selected?.id,
            };
            const coreLabel = selected ? `на Core ${selected.version}` : 'на последнем Core канала';
            const snapshot = { name: draft.name, attempt, coreLabel };
            if (!storage.write(snapshot)) {
                setFeedback({
                    phase: feedback.phase,
                    error: 'Запрос не отправлен. Не удалось сохранить попытку в этой вкладке. Проверьте вход в аккаунт и доступ браузера к хранилищу сайта, затем повторите создание.',
                });
                return;
            }
            setDraft(snapshot);
            setFeedback({ phase: 'creating', error: '' });
        }
        try {
            const system = await createDesignSystem(designSystemsApi, { projectId, ...attempt });
            signal.throwIfAborted();
            storage.clear();
            setQueryCache(`system:${projectId}:${system.id}`, system);
            setQueryCache(`themes:${projectId}:${system.id}`, []);
            onCreated(system.id);
        } catch (failure) {
            if (signal.aborted) return;
            const { text: reason, recovery, nextCursor } = creationFeedback(failure, 'create');
            if (recovery === 'replay') {
                setFeedback({ phase: 'unconfirmed', error: reason });
                return;
            }
            save({ name: draft.name });
            if (recovery === 'edit') {
                setFeedback({ phase: selected ? 'choosing' : 'editing', error: reason });
            } else {
                select('');
                const start = { ...initialSearch, reason, cursor: attempt.composeCoreReleaseId ? undefined : nextCursor };
                setOptions(start);
                await findOptions(start, signal);
            }
        }
    }
    function search() {
        return run((signal) => findOptions(options, signal));
    }
    const submitDisabled = !controls.canSubmit || !draft.name.trim();
    function restart() {
        storage.clear();
        setDraft({ name: '' });
        select('');
        setOptions(initialSearch);
        setFeedback({ phase: 'editing', error: '' });
    }
    function cancel() {
        if (!draft.attempt) storage.clear();
    }
    function submit(event: FormEvent<HTMLFormElement>) {
        event.preventDefault();
        if (!submitDisabled) return run(create);
    }
    return {
        name: draft.name,
        setName: (name: string) => save({ name }),
        error: feedback.error,
        locked: !controls.canEdit,
        canSearch: controls.canSearch,
        releases: options.releases,
        selected: selected?.id,
        select,
        searchAction: options.action,
        search,
        submit,
        cancel,
        restart,
        canRestart: feedback.phase === 'unconfirmed',
        submitDisabled,
        submitLabel: controls.submitLabel,
        status: feedback.progress ?? controls.status,
    };
}
