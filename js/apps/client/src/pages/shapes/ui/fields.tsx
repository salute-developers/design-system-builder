import { useEffect, useState, type InputHTMLAttributes } from 'react';
import { mixedValueHint } from '../../../components/tokenWorkspace/TokenPlatformMenu';

interface CommitInputProps extends Omit<InputHTMLAttributes<HTMLInputElement>, 'value' | 'onChange' | 'onBlur'> {
    /** Сохранённое или несохранённое значение поля. */
    value: string;
    mixed?: boolean;
    /** Проверка ввода перед правкой: текст ошибки или `null`. */
    validate: (raw: string) => string | null;
    onCommit: (raw: string) => void;
    /** Ошибка проверки ввода; `null` — ошибки нет. */
    onIssue: (message: string | null) => void;
}

/**
 * Поле, правка которого применяется при уходе из поля или Enter, после проверки ввода. Неверный ввод остаётся в
 * поле, правка не ставится в очередь; Escape возвращает значение.
 */
export const CommitInput = ({ value, mixed = false, validate, onCommit, onIssue, ...input }: CommitInputProps) => {
    const initialText = mixed ? '' : value;
    const [text, setText] = useState(initialText);
    useEffect(() => setText(initialText), [value, mixed, initialText]);
    const commit = () => {
        const unchanged = mixed ? !text.trim() : text === value;
        if (unchanged) return onIssue(null);
        const message = validate(text);
        onIssue(message);
        if (!message) onCommit(text);
    };
    return (
        <input
            {...input}
            value={text}
            data-platform-mixed={mixed || undefined}
            {...mixedValueHint(mixed)}
            onChange={(event) => setText(event.target.value)}
            onBlur={commit}
            onKeyDown={(event) => {
                if (event.key === 'Enter') commit();
                if (event.key === 'Escape') {
                    setText(initialText);
                    onIssue(null);
                }
            }}
        />
    );
};
