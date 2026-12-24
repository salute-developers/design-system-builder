import { useEffect, useRef, useState, type FormEvent } from 'react';
import { authService, designSystemsApi } from '../../api';
import type { SeedPlatform } from '../../modules/designSystems/domain/designSystem';
import { createDesignSystem } from '../../modules/designSystems/application/createDesignSystem';
import { abortableDelay } from '../../api/abortableDelay';
import { invalidateQueryCache, setQueryCache } from '../../shared/data/useLoad';
import { creationFeedback, TerminalCreationError } from './createSystemFeedback';
import { createDraftStorage, type CreateDraft, type CreateAttempt } from './createSystemDraft';
import { formControls, type CreatePhase } from './createSystemState';

interface FormFeedback {
    phase: CreatePhase;
    error: string;
}

export function useCreateDesignSystem(projectId: string, projectName: string, onCreated: (id: string) => void) {
    const storage = createDraftStorage(projectId, authService.getUserKey());
    const [draft, setDraft] = useState(storage.read);
    const [feedback, setFeedback] = useState<FormFeedback>(() => {
        if (draft.asynchronous && draft.attempt) return { phase: 'replaying', error: '' };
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
    const seedPlatforms: SeedPlatform[] = draft.attempt?.seedPlatforms ?? draft.seedPlatforms ?? ['compose', 'web'];
    const operation = useRef<AbortController>();
    const controls = formControls[feedback.phase];

    useEffect(() => {
        const resume = feedback.phase === 'replaying' ? window.setTimeout(() => void run(create), 0) : undefined;
        return () => {
            window.clearTimeout(resume);
            operation.current?.abort();
        };
        // После возврата в форму возобновляем сохранённую команду один раз.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, []);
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

    async function completeCreation(attempt: CreateAttempt, signal: AbortSignal) {
        const { key, ...body } = attempt;
        let status = draft.operationId
            ? await designSystemsApi.creationStatus(projectId, draft.operationId, signal)
            : await designSystemsApi.startCreation(projectId, body, key, signal);
        signal.throwIfAborted();
        save({ name: draft.name, attempt, asynchronous: true, operationId: status.id });
        while (['pending', 'running'].includes(status.state)) {
            await abortableDelay(1000, signal);
            signal.throwIfAborted();
            status = await designSystemsApi.creationStatus(projectId, status.id, signal);
        }
        if (status.state === 'succeeded') return status.system;
        if (status.state === 'failed') {
            throw new TerminalCreationError(status.status, status.error.code, status.error.message);
        }
        throw new Error('Неизвестный статус создания');
    }

    async function create(signal: AbortSignal) {
        let attempt = draft.attempt;
        if (attempt) {
            setFeedback({ phase: 'replaying', error: '' });
        } else {
            attempt = {
                name: draft.name.trim(),
                projectName,
                seedPlatforms,
                key: crypto.randomUUID(),
            };
            const snapshot = { name: draft.name, attempt, asynchronous: true };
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
            const asynchronous = !draft.attempt || draft.asynchronous;
            const system = asynchronous
                ? await completeCreation(attempt, signal)
                : await createDesignSystem(designSystemsApi, { projectId, ...attempt });

            signal.throwIfAborted();
            storage.clear();
            invalidateQueryCache('projects', `project:${projectId}`, `systems:${projectId}`);
            setQueryCache(`system:${projectId}:${system.id}`, system);
            if (!draft.attempt) setQueryCache(`themes:${projectId}:${system.id}`, []);
            onCreated(system.id);
        } catch (failure) {
            if (signal.aborted) return;
            const { text: reason, recovery } = creationFeedback(failure);
            if (recovery === 'replay') {
                setFeedback({ phase: 'unconfirmed', error: reason });
                return;
            }
            save({ name: draft.name, seedPlatforms });
            setFeedback({ phase: 'editing', error: reason });
        }
    }
    const submitDisabled = !controls.canSubmit || !draft.name.trim();
    function restart() {
        storage.clear();
        setDraft({ name: '' });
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
        setName: (name: string) => save({ name, seedPlatforms }),
        seedPlatforms,
        togglePlatform: (platform: SeedPlatform) => {
            if (!controls.canEdit) return;
            const selected = seedPlatforms.includes(platform)
                ? seedPlatforms.filter((item) => item !== platform)
                : [...seedPlatforms, platform];
            save({ name: draft.name, seedPlatforms: selected });
        },
        error: feedback.error,
        locked: !controls.canEdit,
        submit,
        cancel,
        restart,
        canRestart: feedback.phase === 'unconfirmed',
        submitDisabled,
        submitLabel: controls.submitLabel,
        status: controls.status,
    };
}
