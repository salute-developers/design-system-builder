import { useLayoutEffect, useRef, type Dispatch, type ReactNode, type SetStateAction } from 'react';
import { EditorView, runScopeHandlers, type Panel } from '@codemirror/view';
import {
    SearchQuery,
    getSearchQuery,
    setSearchQuery,
    findNext,
    findPrevious,
    replaceNext,
    replaceAll,
    closeSearchPanel,
} from '@codemirror/search';
import {
    ArrowDownOutline,
    ArrowUpOutline,
    CloseOutline,
    TypographyOutline,
    CodeOutline,
    LetterSpacingOutline,
    SwapHorizOutline,
    SwapHorizCircOutline,
} from '@salutejs/sdds-icons/16';
import { Visible } from '../../components/rendering';

export interface MarkdownSearchState {
    view: EditorView;
    dom: HTMLElement;
    query: SearchQuery;
    readOnly: boolean;
}

/** CodeMirror остаётся единственным владельцем запроса, навигации и замены. React рисует панель через портал. */
export const createMarkdownSearchPanel = (
    view: EditorView,
    setPanel: Dispatch<SetStateAction<MarkdownSearchState | undefined>>,
): Panel => {
    const dom = document.createElement('div');
    dom.className = 'document-search-panel';
    let query = getSearchQuery(view.state);
    let readOnly = view.state.readOnly;
    const publish = () => setPanel({ view, dom, query, readOnly });
    return {
        top: true,
        dom,
        mount: publish,
        update: () => {
            const next = getSearchQuery(view.state);
            if (next.eq(query) && readOnly === view.state.readOnly) return;
            query = next;
            readOnly = view.state.readOnly;
            publish();
        },
        destroy: () => setPanel((current) => (current?.dom === dom ? undefined : current)),
    };
};

const SearchButton = ({
    label,
    children,
    onClick,
    checked,
    disabled,
}: {
    label: string;
    children: ReactNode;
    onClick: () => void;
    checked?: boolean;
    disabled?: boolean;
}) => (
    <button
        type="button"
        className="tw-icon-button"
        title={label}
        aria-label={label}
        role={checked === undefined ? undefined : 'checkbox'}
        aria-checked={checked}
        disabled={disabled}
        onClick={onClick}
    >
        {children}
    </button>
);

export const MarkdownSearchPanel = ({ view, query, readOnly }: MarkdownSearchState) => {
    const input = useRef<HTMLInputElement>(null);
    useLayoutEffect(() => {
        input.current?.focus();
        input.current?.select();
    }, []);
    const update = (
        patch: Partial<Pick<SearchQuery, 'search' | 'replace' | 'caseSensitive' | 'regexp' | 'wholeWord'>>,
    ) => {
        view.dispatch({ effects: setSearchQuery.of(new SearchQuery({ ...getSearchQuery(view.state), ...patch })) });
    };
    return (
        <div
            className="document-search"
            role="search"
            aria-label="Поиск и замена в документе"
            onKeyDown={(event) => {
                if (runScopeHandlers(view, event.nativeEvent, 'search-panel')) event.preventDefault();
                else if (event.key === 'Enter' && event.target instanceof HTMLInputElement) {
                    event.preventDefault();
                    if (event.target.name === 'replace') replaceNext(view);
                    else (event.shiftKey ? findPrevious : findNext)(view);
                }
            }}
        >
            <div className="document-search-row">
                <input
                    ref={input}
                    {...{ 'main-field': 'true' }}
                    name="search"
                    aria-label="Найти"
                    placeholder="Найти"
                    value={query.search}
                    aria-invalid={!!query.search && !query.valid}
                    onChange={(event) => update({ search: event.target.value })}
                />
                <SearchButton
                    label="Предыдущее совпадение (Shift+Enter)"
                    disabled={!query.valid}
                    onClick={() => findPrevious(view)}
                >
                    <ArrowUpOutline aria-hidden="true" />
                </SearchButton>
                <SearchButton
                    label="Следующее совпадение (Enter)"
                    disabled={!query.valid}
                    onClick={() => findNext(view)}
                >
                    <ArrowDownOutline aria-hidden="true" />
                </SearchButton>
                <span className="document-search-divider" aria-hidden="true" />
                <SearchButton
                    label="Учитывать регистр"
                    checked={query.caseSensitive}
                    onClick={() => update({ caseSensitive: !query.caseSensitive })}
                >
                    <TypographyOutline aria-hidden="true" />
                </SearchButton>
                <SearchButton
                    label="Регулярное выражение"
                    checked={query.regexp}
                    onClick={() => update({ regexp: !query.regexp })}
                >
                    <CodeOutline aria-hidden="true" />
                </SearchButton>
                <SearchButton
                    label="Слово целиком"
                    checked={query.wholeWord}
                    onClick={() => update({ wholeWord: !query.wholeWord })}
                >
                    <LetterSpacingOutline aria-hidden="true" />
                </SearchButton>
            </div>
            <Visible when={!readOnly}>
                <div className="document-search-row">
                    <input
                        name="replace"
                        aria-label="Заменить на"
                        placeholder="Заменить на"
                        value={query.replace}
                        onChange={(event) => update({ replace: event.target.value })}
                    />
                    <SearchButton label="Заменить совпадение" disabled={!query.valid} onClick={() => replaceNext(view)}>
                        <SwapHorizOutline aria-hidden="true" />
                    </SearchButton>
                    <SearchButton
                        label="Заменить все совпадения"
                        disabled={!query.valid}
                        onClick={() => replaceAll(view)}
                    >
                        <SwapHorizCircOutline aria-hidden="true" />
                    </SearchButton>
                </div>
            </Visible>
            <div className="document-search-close">
                <SearchButton label="Закрыть поиск (Escape)" onClick={() => closeSearchPanel(view)}>
                    <CloseOutline aria-hidden="true" />
                </SearchButton>
            </div>
        </div>
    );
};
