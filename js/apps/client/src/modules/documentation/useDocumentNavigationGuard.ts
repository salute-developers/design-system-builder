import { useContext, useEffect, useLayoutEffect } from 'react';
import { UNSAFE_NavigationContext } from 'react-router-dom';
import type { DocumentSession } from './DocumentSession';

let onDocumentPop: ((event: PopStateEvent) => void) | undefined;

/** Монтируется внутри BrowserRouter, чтобы подписаться раньше его layout-эффекта. */
export const DocumentHistoryListener = () => {
    useLayoutEffect(() => {
        const onPop = (event: PopStateEvent) => onDocumentPop?.(event);
        window.addEventListener('popstate', onPop, true);
        return () => window.removeEventListener('popstate', onPop, true);
    }, []);
    return null;
};

/**
 * Текущий BrowserRouter не поддерживает useBlocker, которому нужен data router (createBrowserRouter).
 * До перехода на data router перехватываем навигатор и popstate. При обновлении React Router
 * проверяйте сценарий «Назад» и «Вперёд» в design-documentation.spec.ts.
 */
export const useDocumentNavigationGuard = (session: DocumentSession) => {
    const { navigator } = useContext(UNSAFE_NavigationContext);
    useEffect(() => {
        const allowed = () =>
            !session.dirty ||
            window.confirm('Есть несохранённые изменения DESIGN.md. Покинуть документ и отбросить их?');
        const push = navigator.push;
        const replace = navigator.replace;
        const go = navigator.go;
        let index = window.history.state?.idx ?? 0;
        let restore = false;
        let approved = false;
        const guardedPush: typeof push = (...args) => {
            if (allowed()) {
                push.apply(navigator, args);
                index = window.history.state?.idx ?? index;
            }
        };
        const guardedReplace: typeof replace = (...args) => {
            if (allowed()) replace.apply(navigator, args);
        };
        const guardedGo: typeof go = (...args) => {
            if (allowed()) {
                approved = true;
                go.apply(navigator, args);
            }
        };
        navigator.push = guardedPush;
        navigator.replace = guardedReplace;
        navigator.go = guardedGo;
        const pop = (event: PopStateEvent) => {
            if (restore) {
                restore = false;
                event.stopImmediatePropagation();
                return;
            }
            const next = event.state?.idx ?? index;
            if (!approved && !allowed()) {
                event.stopImmediatePropagation();
                restore = true;
                window.history.go(index - next);
            } else {
                index = next;
            }
            approved = false;
        };
        const unload = (event: BeforeUnloadEvent) => {
            if (session.dirty) {
                event.preventDefault();
                event.returnValue = '';
            }
        };
        onDocumentPop = pop;
        window.addEventListener('beforeunload', unload);
        return () => {
            if (navigator.push === guardedPush) navigator.push = push;
            if (navigator.replace === guardedReplace) navigator.replace = replace;
            if (navigator.go === guardedGo) navigator.go = go;
            if (onDocumentPop === pop) onDocumentPop = undefined;
            window.removeEventListener('beforeunload', unload);
        };
    }, [navigator, session]);
};
