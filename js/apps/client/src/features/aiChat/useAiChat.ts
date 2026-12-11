import { useCallback, useEffect, useRef, useState } from 'react';

import {
    AiChatError,
    type AiChatEvent,
    type AiChatMessage,
    type AiChatStatus,
    type AiScreenContext,
    getAiChatStatus,
    startAiTurn,
    stopAiTurn,
    streamAiTurn,
} from '../../api/aiChat';
import { authService } from '../../api/authService';
import type { ReadCard } from './McpReadCard';
import { EMPTY_REPLY_TEXT, rejectionText, toolLabel, toolErrorText, turnErrorText } from './aiChatTexts';

/** Строка ленты панели. */
export type AiChatItem =
    /** `sending` — сообщение отправлено, а ответа на запуск хода ещё нет. */
    | { kind: 'user'; id: string; text: string; sending?: boolean }
    | { kind: 'assistant'; id: string; text: string }
    | { kind: 'step'; id: string; label: string; state: 'running' | 'done' | 'failed'; detail?: string }
    | { kind: 'card'; id: string; card: ReadCard }
    | { kind: 'notice'; id: string; text: string; tone: 'info' | 'error' };

/** Операция, ожидающая решения пользователя. */
export interface PendingConfirmation {
    callId: string;
    tool: string;
    reason: 'destructive' | 'write_limit';
    confirmationToken: string;
    arguments: Record<string, unknown>;
}

interface Options {
    projectId: string;
    designSystemId: string;
    /** Текущий контекст экрана; читается в момент отправки. */
    getContext?: () => AiScreenContext | undefined;
    /** Подменяется в тестах. */
    newKey?: () => string;
    /** Чтение хода закончилось, и в ходе была запись, которая могла пройти: редактор пора перечитать. */
    onTurnWrote?: () => void;
}

const INTERRUPTED: AiChatMessage = { role: 'interrupted' };

/** Коды агента, при которых запись точно не исполнялась. */
const NOT_EXECUTED_CODES = new Set(['user_rejected', 'not_confirmed', 'tool_not_allowed', 'invalid_arguments']);

/** Результат инструмента записи, которая могла пройти, в том числе с неизвестным исходом (`OUTCOME_UNKNOWN`). */
const mayHaveWritten = (event: AiChatEvent) =>
    event.type === 'tool_result' && event.write && !(event.code && NOT_EXECUTED_CODES.has(event.code));

/** Ход другой вкладки: его проект нужен, чтобы остановить ход из другого проекта. */
interface ForeignTurn {
    turnId: string;
    projectId: string;
}

/** Исход запуска хода: принят, отклонён со статусом или неизвестен (сеть не ответила). */
type StartOutcome =
    | { kind: 'accepted' }
    | { kind: 'rejected'; error: AiChatError }
    | { kind: 'unknown' }
    /** Пока шёл запрос, разговор сбросили или сменили DS: результат к текущему разговору не относится. */
    | { kind: 'stale' };

/** Отказы, после которых решение по подтверждению можно повторить тем же токеном. */
const isTemporary = (error: AiChatError) =>
    error.status === 0 || error.status === 413 || error.status === 429 || error.status === 503;

/**
 * Состояние чата: история только в памяти вкладки, ход в фоне на сервере, восстановление потока и пометка
 * `interrupted`, если связь с ходом потеряна безвозвратно.
 */
export const useAiChat = ({
    projectId,
    designSystemId,
    getContext,
    newKey = () => crypto.randomUUID(),
    onTurnWrote,
}: Options) => {
    const [status, setStatus] = useState<AiChatStatus | null>(null);
    const [items, setItems] = useState<AiChatItem[]>([]);
    const [pending, setPending] = useState<PendingConfirmation | null>(null);
    const [activeTurnId, setActiveTurnId] = useState<string | null>(null);
    const [foreignTurn, setForeignTurn] = useState<ForeignTurn | null>(null);
    const [starting, setStarting] = useState(false);
    /** Поколение разговора: растёт при сбросе и размонтировании, отбрасывает ответы прежнего разговора. */
    const generation = useRef(0);
    const history = useRef<AiChatMessage[]>([]);
    /** Размер истории в символах JSON: по нему панель предупреждает о длинном разговоре. */
    const [historyChars, setHistoryChars] = useState(0);
    const setHistory = useCallback((messages: AiChatMessage[]) => {
        history.current = messages;
        setHistoryChars(messages.length ? JSON.stringify(messages).length : 0);
    }, []);
    const abort = useRef<AbortController | null>(null);
    const counter = useRef(0);
    const turnWrote = useRef(onTurnWrote);
    turnWrote.current = onTurnWrote;

    const add = useCallback((item: AiChatItem) => setItems((current) => [...current, item]), []);
    const notice = useCallback(
        (text: string, tone: 'info' | 'error' = 'error') =>
            add({ kind: 'notice', id: `item-${++counter.current}`, text, tone }),
        [add],
    );

    useEffect(() => {
        let cancelled = false;
        getAiChatStatus(projectId)
            .then((value) => !cancelled && setStatus(value))
            .catch(() => !cancelled && setStatus({ enabled: false }));
        return () => {
            cancelled = true;
        };
    }, [projectId]);

    const markInterrupted = useCallback(() => {
        // Ход оборвался до итогового `state`: подтверждаемого вызова в истории нет, решение по нему не примут.
        setPending(null);
        if (history.current[history.current.length - 1]?.role !== 'interrupted')
            setHistory([...history.current, INTERRUPTED]);
        notice('Связь с ходом потеряна, исход изменений неизвестен. Проверьте изменения в редакторе.');
    }, [notice, setHistory]);

    const handleEvent = useCallback(
        (event: AiChatEvent, attached: boolean) => {
            switch (event.type) {
                case 'tool_started':
                    add({ kind: 'step', id: event.callId, label: toolLabel(event.tool), state: 'running' });
                    break;
                case 'tool_result':
                    setItems((current) => {
                        const step: AiChatItem = {
                            kind: 'step',
                            id: event.callId,
                            label: toolLabel(event.tool),
                            state: event.isError ? 'failed' : 'done',
                            detail: event.isError ? toolErrorText(event.code, event.backendCode) : undefined,
                        };
                        const index = current.findIndex((item) => item.kind === 'step' && item.id === event.callId);
                        if (index < 0) return [...current, step];
                        return current.map((item, position) => (position === index ? step : item));
                    });
                    break;
                case 'confirmation_required':
                    // Решение по ходу другой вкладки принимается там: только у неё история с этим вызовом.
                    if (attached) {
                        notice('Ассистент ждёт подтверждения операции во вкладке, где начат разговор.', 'info');
                        break;
                    }
                    setPending({
                        callId: event.callId,
                        tool: event.tool,
                        reason: event.reason,
                        confirmationToken: event.confirmationToken,
                        arguments: event.arguments,
                    });
                    break;
                case 'message':
                    // Старый сервер присылает пустой ответ модели как `message`: пустую строку не показываем.
                    if (event.text.trim())
                        add({ kind: 'assistant', id: `item-${++counter.current}`, text: event.text });
                    break;
                case 'state':
                    // Ход другой вкладки не заменяет историю этой вкладки.
                    if (!attached) {
                        setHistory(event.messages);
                        const start = event.messages.map(message => message.role).lastIndexOf('user');
                        const turn = event.messages.slice(start + 1);
                        const calls = turn.flatMap(message => message.toolCalls ?? []);
                        const cards: AiChatItem[] = [];
                        for (const message of turn) {
                            const result = message.toolResult;
                            if (!result || result.isError || !['tokens_list','token_values_get','component_config_get'].includes(result.name)) continue;
                            try {
                                const payload = JSON.parse(result.content);
                                if (!payload || typeof payload !== 'object') continue;
                                cards.push({kind:'card', id:'card-' + result.callId, card:{
                                    operation:result.name, payload,
                                    args:calls.find(call => call.id === result.callId)?.arguments ?? {},
                                }});
                            } catch { /* Усечённый результат остаётся в текстовом ответе. */ }
                        }
                        if (cards.length) setItems(current => [...current, ...cards.filter(card => !current.some(item => item.id === card.id))]);
                    }
                    break;
                case 'error':
                    // Пустой ответ — тот же итог, что ход без ответа, и показывается тем же тоном.
                    notice(turnErrorText(event.code, event.message), event.code === 'empty_reply' ? 'info' : 'error');
                    break;
                case 'done':
                    break;
            }
        },
        [add, notice, setHistory],
    );

    const follow = useCallback(
        async (turnId: string, attached: boolean, from: number) => {
            if (from !== generation.current) return;
            abort.current?.abort();
            const controller = new AbortController();
            abort.current = controller;
            setActiveTurnId(turnId);
            let wrote = false;
            let answered = false;
            let done = false;
            try {
                await streamAiTurn({
                    projectId,
                    turnId,
                    signal: controller.signal,
                    received: (event) => {
                        if (mayHaveWritten(event)) wrote = true;
                        if (
                            (event.type === 'message' && event.text.trim()) ||
                            event.type === 'error' ||
                            event.type === 'confirmation_required'
                        )
                            answered = true;
                        if (event.type === 'done') done = true;
                        handleEvent(event, attached);
                    },
                });
                // Ход своей вкладки закончился без ответа: без итога пользователь не поймёт, что произошло.
                if (done && !answered && !attached && from === generation.current) notice(EMPTY_REPLY_TEXT, 'info');
            } catch {
                if (!controller.signal.aborted && !attached) markInterrupted();
            } finally {
                if (abort.current === controller) {
                    abort.current = null;
                    setActiveTurnId(null);
                }
                // Чтение закончилось (`done`, обрыв или пометка прерванным): поток инвалидации мог не доставить правки.
                // После сброса разговора или ухода из DS ход к открытому редактору уже не относится.
                if (wrote && from === generation.current) turnWrote.current?.();
            }
        },
        [handleEvent, markInterrupted, notice, projectId],
    );

    /** «Остановить» нажали, пока ход запускается: `turnId` ещё нет, DELETE уйдёт, когда он придёт. */
    const stopRequested = useRef(false);

    /** Отправляет DELETE; true — ход остановлен или его уже нет, false — сбой, остановку можно повторить. */
    const sendStop = useCallback(
        async (target: ForeignTurn) => {
            try {
                await stopAiTurn(target.projectId, target.turnId);
            } catch (error) {
                // turn_unknown: хода уже нет, останавливать нечего. Иначе ход может идти дальше.
                if (!(error instanceof AiChatError && error.code === 'turn_unknown')) {
                    notice('Не удалось остановить ход. Попробуйте ещё раз.');
                    return false;
                }
            }
            return true;
        },
        [notice],
    );

    const start = useCallback(
        async (
            messages: AiChatMessage[],
            confirmations: { confirmationToken: string; approved: boolean }[] = [],
            userText?: string,
        ): Promise<StartOutcome> => {
            // Сообщение видно сразу с пометкой отправки; после ответа на запуск пометка снимается или строка убирается.
            const userId = userText !== undefined ? `item-${++counter.current}` : undefined;
            if (userId !== undefined && userText !== undefined)
                add({ kind: 'user', id: userId, text: userText, sending: true });
            const shown = () =>
                setItems((current) =>
                    current.map((item) =>
                        item.kind === 'user' && item.id === userId
                            ? { kind: 'user', id: item.id, text: item.text }
                            : item,
                    ),
                );
            const dropped = () => setItems((current) => current.filter((item) => item.id !== userId));
            const from = generation.current;
            const stale = () => from !== generation.current;
            let turnId: string;
            setStarting(true);
            stopRequested.current = false;
            try {
                turnId = await startAiTurn({
                    projectId,
                    designSystemId,
                    messages,
                    confirmations,
                    idempotencyKey: newKey(),
                    context: getContext?.(),
                });
            } catch (error) {
                if (stale()) {
                    dropped();
                    return { kind: 'stale' };
                }
                setStarting(false);
                // Своего хода нет (отказ) или его id неизвестен (сеть): останавливать нечего.
                stopRequested.current = false;
                const failure = error instanceof AiChatError ? error : new AiChatError(0, 'unknown');
                if (failure.code === 'network_error') {
                    // Ход мог быть принят: сообщение остаётся в истории, исход помечаем неизвестным.
                    shown();
                    setHistory(messages);
                    markInterrupted();
                    return { kind: 'unknown' };
                }
                // Отказ: сообщение не принято, его текст вернётся в поле ввода.
                dropped();
                if (failure.code === 'ai_busy') {
                    const active = failure.details.activeTurnId;
                    const busyProject = failure.details.projectId ?? projectId;
                    if (failure.details.designSystemId === designSystemId && busyProject === projectId && active) {
                        notice('Предыдущий запрос ещё выполняется, показываем его ход.', 'info');
                        void follow(active, true, from);
                    } else {
                        setForeignTurn(active ? { turnId: active, projectId: busyProject } : null);
                        notice('Идёт запрос в другой вкладке.', 'info');
                    }
                } else {
                    notice(rejectionText(failure.status, failure.code, failure.retryAfterSeconds));
                }
                return { kind: 'rejected', error: failure };
            }
            if (stale()) {
                dropped();
                // Разговор сбросили, пока ход запускался: запрошенную остановку всё равно отправляем.
                if (stopRequested.current) void sendStop({ projectId, turnId });
                stopRequested.current = false;
                return { kind: 'stale' };
            }
            setStarting(false);
            shown();
            setHistory(messages);
            setForeignTurn(null);
            // Новое сообщение закрывает предложенную операцию: сервер добавит ей результат not_confirmed.
            setPending(null);
            if (stopRequested.current) {
                stopRequested.current = false;
                // Ход читаем и дальше: сервер завершит его событиями `stopped`, `state` и `done`.
                void sendStop({ projectId, turnId });
            }
            await follow(turnId, false, from);
            return { kind: 'accepted' };
        },
        [add, designSystemId, follow, getContext, markInterrupted, newKey, notice, projectId, sendStop, setHistory],
    );

    /** Отправляет сообщение; false — сообщение не принято и остаётся в поле ввода. */
    const send = useCallback(
        async (text: string) => {
            const message: AiChatMessage = { role: 'user', text };
            const outcome = await start([...history.current, message], [], text);
            return outcome.kind !== 'rejected';
        },
        [start],
    );

    /** Решение уже отправляется: второй клик до перерендера не должен запустить второй ход. */
    const deciding = useRef(false);
    const decide = useCallback(
        async (approved: boolean) => {
            const confirmation = pending;
            // `confirmation_required` приходит раньше итогового `state`: до конца хода в истории нет подтверждаемого вызова.
            if (!confirmation || deciding.current || starting || activeTurnId !== null) return;
            deciding.current = true;
            setPending(null);
            let outcome: StartOutcome;
            try {
                outcome = await start(history.current, [
                    { confirmationToken: confirmation.confirmationToken, approved },
                ]);
            } finally {
                deciding.current = false;
            }
            // Временный отказ или неизвестный исход: решение можно повторить тем же токеном, сервер вернёт тот же ход.
            if (outcome.kind === 'unknown' || (outcome.kind === 'rejected' && isTemporary(outcome.error)))
                setPending(confirmation);
        },
        [activeTurnId, pending, start, starting],
    );

    const stop = useCallback(async () => {
        const target = activeTurnId ? { projectId, turnId: activeTurnId } : foreignTurn;
        if (!target) {
            if (starting) stopRequested.current = true;
            return;
        }
        // При сбое кнопка остаётся для повтора.
        if (!(await sendStop(target))) return;
        // Пока шёл DELETE, ход другой вкладки мог смениться: снимаем только тот, который останавливали.
        setForeignTurn((current) => (current === target ? null : current));
    }, [activeTurnId, foreignTurn, projectId, sendStop, starting]);

    const reset = useCallback(() => {
        generation.current++;
        setStarting(false);
        stopRequested.current = false;
        abort.current?.abort();
        setHistory([]);
        setItems([]);
        setPending(null);
        setForeignTurn(null);
    }, [setHistory]);

    // Разговор принадлежит дизайн-системе: при переходе в другую DS или проект начинается новый.
    const scope = `${projectId}:${designSystemId}`;
    const previousScope = useRef(scope);
    useEffect(() => {
        if (previousScope.current === scope) return;
        previousScope.current = scope;
        reset();
    }, [reset, scope]);

    // При выходе останавливаем ход, пока токен ещё действителен.
    useEffect(() => {
        const unsubscribe = authService.onBeforeLogout(async () => {
            if (activeTurnId) await stopAiTurn(projectId, activeTurnId).catch(() => undefined);
        });
        return () => {
            unsubscribe();
        };
    }, [activeTurnId, projectId]);

    useEffect(
        () => () => {
            generation.current++;
            abort.current?.abort();
        },
        [],
    );

    return {
        status,
        items,
        pending,
        /** Идёт запуск или ход: отправка и «Новый чат» недоступны. */
        running: starting || activeTurnId !== null,
        foreignTurn: foreignTurn !== null,
        historySnapshot: () => history.current,
        historyChars,
        send,
        decide,
        stop,
        reset,
    };
};
