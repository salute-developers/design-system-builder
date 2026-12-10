import { Visible } from '../../components/rendering';
import { useState } from 'react';
import { Modal } from '../../components/Overlay/Overlay';
import { MarkdownPreview } from './MarkdownPreview';
import type { DocumentDialog } from './DocumentSession';
export const DocumentConflictDialog = ({
    dialog,
    saving,
    error,
    onCancel,
    onResolve,
}: {
    dialog: DocumentDialog;
    saving: boolean;
    error?: string;
    onCancel: () => void;
    onResolve: (text: string) => void;
}) => {
    const [resolved, setResolved] = useState<Record<number, string[]>>({});
    const [edited, setEdited] = useState<Record<number, string>>({});
    const [whole, setWhole] = useState<string>();
    const [preview, setPreview] = useState(false);
    const unresolved = dialog.fragments.some(
        (fragment, index) => fragment.kind === 'conflict' && resolved[index] === undefined,
    );
    const result = dialog.fragments
        .flatMap((fragment, index) => (fragment.kind === 'text' ? fragment.lines : (resolved[index] ?? [])))
        .join('\n');
    const choose = (index: number, lines: string[]) => {
        setResolved((current) => ({ ...current, [index]: lines }));
        setEdited((current) => ({ ...current, [index]: lines.join('\n') }));
        setWhole(undefined);
    };
    return (
        <Modal
            title="Разрешить конфликты"
            className="document-conflict-modal"
            onClose={onCancel}
            closeDisabled={saving}
            subtitle={
                dialog.purpose === 'local'
                    ? 'Поздний ввод будет перенесён в редактор без сохранения на сервер.'
                    : 'Непересекающиеся правки уже объединены.'
            }
        >
            <div className="document-conflict-body">
                <Visible when={!!error}>
                    <p role="alert">{error}</p>
                </Visible>
                {dialog.fragments.map((fragment, index) => {
                    if (fragment.kind !== 'conflict') return null;
                    const manualText = edited[index] ?? (resolved[index] ?? fragment.mine).join('\n');
                    return (
                        <section className="document-conflict" key={index}>
                            <h3>
                                Фрагмент {index + 1} <Visible when={resolved[index] !== undefined}>· Разрешён</Visible>
                            </h3>
                            <details>
                                <summary>Исходный вариант</summary>
                                <pre>{fragment.base.join('\n') || '(пусто)'}</pre>
                            </details>
                            <div className="document-variants">
                                <div>
                                    <h4>Ваш вариант</h4>
                                    <pre>{fragment.mine.join('\n') || '(удалено)'}</pre>
                                    <button disabled={saving} onClick={() => choose(index, fragment.mine)}>
                                        Оставить мой
                                    </button>
                                </div>
                                <div>
                                    <h4>Сохранённый вариант</h4>
                                    <pre>{fragment.remote.join('\n') || '(удалено)'}</pre>
                                    <button disabled={saving} onClick={() => choose(index, fragment.remote)}>
                                        Оставить сохранённый
                                    </button>
                                </div>
                            </div>
                            <label>
                                Ручной результат
                                <textarea
                                    aria-label={`Ручной результат фрагмента ${index + 1}`}
                                    disabled={saving}
                                    value={manualText}
                                    onChange={(event) => {
                                        const value = event.target.value;
                                        setEdited((current) => ({ ...current, [index]: value }));
                                        setResolved((current) => {
                                            const next = { ...current };
                                            delete next[index];
                                            return next;
                                        });
                                        setWhole(undefined);
                                    }}
                                />
                            </label>
                            <button
                                disabled={saving}
                                onClick={() => {
                                    const value = manualText;
                                    choose(index, value ? value.split('\n') : []);
                                }}
                            >
                                Подтвердить ручной результат
                            </button>
                        </section>
                    );
                })}
                <Visible when={!unresolved}>
                    <section>
                        <h3>Итоговый документ</h3>
                        <button onClick={() => setPreview(!preview)}>
                            {preview ? 'Редактировать результат' : 'Предпросмотр результата'}
                        </button>
                        <Visible when={preview}>
                            <MarkdownPreview content={whole ?? result} />
                        </Visible>
                        <Visible when={!preview}>
                            <textarea
                                className="document-result"
                                aria-label="Итоговый документ"
                                disabled={saving}
                                value={whole ?? result}
                                onChange={(event) => setWhole(event.target.value)}
                            />
                        </Visible>
                    </section>
                </Visible>
            </div>
            <footer>
                <button disabled={saving} onClick={onCancel}>
                    Отмена
                </button>
                <button className="primary" disabled={unresolved || saving} onClick={() => onResolve(whole ?? result)}>
                    {dialog.purpose === 'local' ? 'Применить в редактор' : 'Сохранить результат'}
                </button>
            </footer>
        </Modal>
    );
};
