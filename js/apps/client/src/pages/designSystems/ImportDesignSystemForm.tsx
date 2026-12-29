import type { ChangeEvent, FormEvent } from 'react';
import { useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { ApiError } from '../../api';
import { choose } from '../../components/rendering';
import { importThemeFile } from '../../modules/designSystems/application/importThemeFile';
import type { ImportedDesignSystem } from '../../modules/designSystems/domain/designSystem';

const importErrorText = (error: unknown) => {
    if (!(error instanceof ApiError)) return 'Не удалось импортировать дизайн-систему.';
    if (error.status === 403) return 'Недостаточно прав для импорта в этот проект.';
    if (error.status === 409) return 'Конфликт при создании: попробуйте другое название.';
    if (error.status === 413) return 'Архив темы превышает допустимый размер.';
    if (error.status === 400) return error.message;
    return 'Не удалось импортировать дизайн-систему.';
};

/** Загружает ZIP без чтения содержимого; импортом управляет сервер. */
export const ImportDesignSystemForm = ({
    projectId,
    projectName,
    onImported,
}: {
    projectId: string;
    projectName: string;
    onImported: (result: ImportedDesignSystem) => void;
}) => {
    const [file, setFile] = useState<File | null>(null);
    const [name, setName] = useState('');
    const [error, setError] = useState('');
    const [busy, setBusy] = useState(false);
    const key = useRef<string | null>(null);

    const chooseFile = (event: ChangeEvent<HTMLInputElement>) => {
        const selected = event.target.files?.[0] ?? null;
        key.current = null;
        setError('');
        if (selected && !selected.name.toLowerCase().endsWith('.zip')) {
            setFile(null);
            setError('Выберите ZIP-архив темы.');
            return;
        }
        setFile(selected);
    };

    const submit = async (event: FormEvent<HTMLFormElement>) => {
        event.preventDefault();
        if (!file) return setError('Выберите ZIP-архив темы.');
        setBusy(true);
        setError('');
        try {
            key.current ??= crypto.randomUUID();
            onImported(await importThemeFile(projectId, projectName, name.trim(), file, key.current));
        } catch (failure) {
            setError(importErrorText(failure));
            setBusy(false);
        }
    };

    return (
        <form onSubmit={submit} noValidate>
            <header>
                <h1 id="create-design-system-title">Импортировать дизайн-систему</h1>
                <p>Дизайн-система со всеми темами архива будет создана внутри проекта {projectName}.</p>
            </header>
            <label className="create-design-system-field">
                <span>Файл темы</span>
                <span className={choose(busy, 'create-design-system-file', 'create-design-system-file is-disabled')}>
                    <input
                        type="file"
                        name="themeFile"
                        accept=".zip,application/zip"
                        onChange={chooseFile}
                        disabled={busy}
                        aria-label="Файл темы"
                    />
                    <span className={choose(Boolean(file), 'is-placeholder', '')}>{file?.name || 'Файл .zip'}</span>
                    <span className="create-design-system-file-action" aria-hidden="true">
                        Выбрать
                    </span>
                </span>
            </label>
            <label className="create-design-system-field">
                <span>Название</span>
                <input
                    name="name"
                    value={name}
                    placeholder="Имя файла архива"
                    disabled={busy}
                    onChange={(event) => {
                        setName(event.target.value);
                        key.current = null;
                    }}
                    aria-invalid={Boolean(error)}
                />
                {error && <small role="alert">{error}</small>}
            </label>
            <footer>
                <Link className="secondary" to={`/projects/${projectId}`}>
                    Отмена
                </Link>
                <button type="submit" className="primary" disabled={busy || !file}>
                    {choose(busy, 'Импортировать', 'Импортируем…')}
                </button>
            </footer>
        </form>
    );
};
