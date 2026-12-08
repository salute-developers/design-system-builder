import { ArrowBackOutline, ArrowForwardOutline, EyeOutline } from '@salutejs/sdds-icons/16';
import { useLayoutEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { MarkdownSearchPanel, createMarkdownSearchPanel, type MarkdownSearchState } from './MarkdownSearchPanel';
import { Compartment, EditorState, Transaction } from '@codemirror/state';
import { EditorView, keymap, drawSelection, highlightActiveLine } from '@codemirror/view';
import { defaultKeymap, history, historyKeymap, undo, redo, indentWithTab } from '@codemirror/commands';
import { search, searchKeymap, openSearchPanel } from '@codemirror/search';
import { markdown, markdownLanguage } from '@codemirror/lang-markdown';
import { syntaxHighlighting, HighlightStyle, indentUnit } from '@codemirror/language';
import { tags } from '@lezer/highlight';

const theme = EditorView.theme({
    '&': { height: '100%', color: 'var(--builder-text-primary)', backgroundColor: 'var(--builder-bg-primary)' },
    '.cm-scroller': {
        overflow: 'auto',
        fontFamily: 'ui-monospace, SFMono-Regular, Consolas, monospace',
        fontSize: '12px',
        lineHeight: '20px',
    },
    '.cm-content': {
        padding: 'var(--tw-space-xl) var(--tw-space-xxl)',
        minHeight: '100%',
        caretColor: 'var(--builder-text-primary)',
    },
    '.cm-activeLine': { backgroundColor: 'var(--builder-bg-hover)' },
    '.cm-cursor': { borderLeftColor: 'var(--builder-text-primary)' },
    '&.cm-focused': { outline: 'none' },
    '&.cm-focused .cm-selectionBackground, .cm-selectionBackground, ::selection': {
        backgroundColor: 'var(--builder-bg-selected, #3a465b)',
    },
    '.cm-panels': { color: 'var(--builder-text-primary)', backgroundColor: 'var(--builder-bg-secondary)' },
});
const highlighting = syntaxHighlighting(
    HighlightStyle.define([
        { tag: tags.heading, color: 'var(--builder-text-primary)', fontWeight: '600' },
        { tag: tags.strong, fontWeight: '700' },
        { tag: tags.emphasis, fontStyle: 'italic' },
        { tag: [tags.link, tags.url], color: 'var(--p-accent, #2b8ced)' },
        { tag: [tags.monospace, tags.processingInstruction], color: 'var(--builder-text-secondary)' },
        { tag: tags.quote, color: 'var(--builder-text-secondary)' },
    ]),
);
export const MarkdownEditor = ({
    value,
    onChange,
    onSave,
    disabled = false,
    preview = false,
    onTogglePreview,
}: {
    value: string;
    onChange: (value: string) => void;
    onSave: () => void;
    disabled?: boolean;
    preview?: boolean;
    onTogglePreview?: () => void;
}) => {
    const [searchPanel, setSearchPanel] = useState<MarkdownSearchState>();
    const host = useRef<HTMLDivElement>(null);
    const editability = useRef(new Compartment());
    const view = useRef<EditorView>();
    const callbacks = useRef({ onChange, onSave });
    callbacks.current = { onChange, onSave };
    useLayoutEffect(() => {
        if (!host.current) return;
        const editor = new EditorView({
            parent: host.current,
            state: EditorState.create({
                doc: value,
                extensions: [
                    history(),
                    search({ top: true, createPanel: (view) => createMarkdownSearchPanel(view, setSearchPanel) }),
                    EditorState.phrases.of({
                        Find: 'Найти',
                        Replace: 'Заменить на',
                        next: 'Далее',
                        previous: 'Назад',
                        all: 'Все',
                        'match case': 'Учитывать регистр',
                        regexp: 'Регулярное выражение',
                        'by word': 'Слово целиком',
                        replace: 'Заменить',
                        'replace all': 'Заменить всё',
                        close: 'Закрыть поиск',
                        'current match': 'Текущее совпадение',
                        'on line': 'в строке',
                        'replaced match on line $': 'Заменено совпадение в строке $',
                        'replaced $ matches': 'Заменено совпадений: $',
                    }),
                    EditorState.tabSize.of(4),
                    indentUnit.of('\t'),
                    drawSelection(),
                    highlightActiveLine(),
                    markdown({ base: markdownLanguage }),
                    theme,
                    highlighting,
                    EditorView.lineWrapping,
                    EditorView.contentAttributes.of({
                        'aria-label': 'Исходный Markdown DESIGN.md',
                        'aria-description':
                            'Tab — отступ, Shift+Tab — уменьшить отступ. Escape, затем Tab — выйти из редактора.',
                    }),
                    editability.current.of([EditorState.readOnly.of(disabled), EditorView.editable.of(!disabled)]),
                    keymap.of([
                        {
                            key: 'Mod-s',
                            run: () => {
                                callbacks.current.onSave();
                                return true;
                            },
                        },
                        indentWithTab,
                        ...defaultKeymap,
                        ...historyKeymap,
                        ...searchKeymap,
                    ]),
                    EditorView.updateListener.of((update) => {
                        if (update.docChanged) callbacks.current.onChange(update.state.doc.toString());
                    }),
                ],
            }),
        });
        view.current = editor;
        return () => {
            editor.destroy();
            view.current = undefined;
        };
        // Внешние изменения документа применяются транзакцией ниже, без пересоздания истории ввода.
    }, []);
    useLayoutEffect(() => {
        view.current?.dispatch({
            effects: editability.current.reconfigure([
                EditorState.readOnly.of(disabled),
                EditorView.editable.of(!disabled),
            ]),
        });
    }, [disabled]);
    useLayoutEffect(() => {
        const editor = view.current;
        if (editor && editor.state.doc.toString() !== value)
            editor.dispatch({
                changes: { from: 0, to: editor.state.doc.length, insert: value },
                annotations: Transaction.addToHistory.of(false),
            });
    }, [value]);
    const insert = (before: string, after = '') => {
        const editor = view.current;
        if (!editor || disabled) return;
        const { from, to } = editor.state.selection.main;
        editor.dispatch({
            changes: { from, to, insert: before + editor.state.sliceDoc(from, to) + after },
            selection: { anchor: from + before.length, head: to + before.length },
        });
        editor.focus();
    };
    const command = (operation: (view: EditorView) => boolean) => {
        if (view.current) {
            operation(view.current);
            view.current.focus();
        }
    };
    return (
        <div className="document-source">
            <div className="document-formatting" role="toolbar" aria-label="Форматирование Markdown">
                <button type="button" disabled={disabled} onClick={() => insert('## ')} title="Заголовок">
                    H
                </button>
                <button type="button" disabled={disabled} onClick={() => insert('**', '**')} title="Полужирный">
                    <strong>B</strong>
                </button>
                <button type="button" disabled={disabled} onClick={() => insert('*', '*')} title="Курсив">
                    <em>I</em>
                </button>
                <button type="button" disabled={disabled} onClick={() => insert('- ')}>
                    Список
                </button>
                <button type="button" disabled={disabled} onClick={() => insert('[', '](https://)')}>
                    Ссылка
                </button>
                <button type="button" disabled={disabled} onClick={() => insert('`', '`')}>
                    Код
                </button>
                <button
                    type="button"
                    disabled={disabled}
                    onClick={() => insert('\n| Заголовок | Значение |\n| --- | --- |\n| Текст | Текст |\n')}
                >
                    Таблица
                </button>
                <button
                    type="button"
                    disabled={disabled}
                    onClick={() => command(undo)}
                    aria-label="Отменить ввод"
                    title="Отменить ввод"
                    className="tw-icon-button"
                >
                    <ArrowBackOutline aria-hidden="true" />
                </button>
                <button
                    type="button"
                    disabled={disabled}
                    onClick={() => command(redo)}
                    aria-label="Повторить ввод"
                    title="Повторить ввод"
                    className="tw-icon-button"
                >
                    <ArrowForwardOutline aria-hidden="true" />
                </button>
                <button
                    type="button"
                    onClick={() => {
                        if (view.current) openSearchPanel(view.current);
                    }}
                >
                    Поиск
                </button>
                <button
                    type="button"
                    className="tw-icon-button document-preview-toggle"
                    title={preview ? 'Скрыть предпросмотр' : 'Показать предпросмотр'}
                    aria-label={preview ? 'Скрыть предпросмотр' : 'Показать предпросмотр'}
                    disabled={disabled}
                    aria-pressed={preview}
                    aria-controls="document-live-preview"
                    onClick={onTogglePreview}
                >
                    <EyeOutline aria-hidden="true" />
                </button>
            </div>
            <div className="document-codemirror" ref={host} />
            {searchPanel ? createPortal(<MarkdownSearchPanel {...searchPanel} />, searchPanel.dom) : null}
        </div>
    );
};
