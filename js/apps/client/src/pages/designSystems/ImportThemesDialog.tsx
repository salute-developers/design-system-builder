import type { ChangeEvent, FormEvent } from 'react';
import { useRef, useState } from 'react';

import { ApiError } from '../../api';
import { trapDialogTabKey } from '../../components/Overlay/Overlay';
import { Visible } from '../../components/rendering';
import { designSystemsApi } from '../../modules/designSystems/data/designSystemsApi';
import {
    normalizeArchiveTenantName,
    readArchiveTenants,
} from '../../modules/designSystems/application/readArchiveTenants';

const NO_THEMES = 'Архив не содержит тем';

const importErrorText = (error: unknown) => {
    if (!(error instanceof ApiError)) return 'Не удалось импортировать темы.';
    if (error.status === 403) return 'Недостаточно прав для импорта тем.';
    if (error.status === 413) return 'Архив превышает допустимый размер.';
    if (error.status === 409 || error.status === 400) return error.message;
    return 'Не удалось импортировать темы.';
};

/**
 * Окно импорта тем из ZIP в существующую дизайн-систему: клиент читает только имена тем из `meta.json` папок,
 * отмеченные темы и исходный файл уходят одним запросом. Темы с занятым именем показываются без отметки.
 */
export const ImportThemesDialog = ({
    projectId,
    designSystemId,
    existing,
    onClose,
    onImported,
}: {
    projectId: string;
    designSystemId: string;
    /** Имена тем дизайн-системы. */
    existing: string[];
    onClose: () => void;
    onImported: () => void;
}) => {
    const taken = new Set(existing.map((name) => normalizeArchiveTenantName(name).toLowerCase()));
    const [file, setFile] = useState<File | null>(null);
    const [names, setNames] = useState<string[]>([]);
    const [selected, setSelected] = useState<Set<string>>(new Set());
    const [error, setError] = useState('');
    const [busy, setBusy] = useState(false);
    const key = useRef<string | null>(null);
    // Ответ чтения прежнего файла, пришедший после выбора нового, не должен подменить выбор.
    const reading = useRef(0);
    const isTaken = (name: string) => taken.has(name.toLowerCase());

    const chooseFile = async (event: ChangeEvent<HTMLInputElement>) => {
        const chosen = event.target.files?.[0] ?? null;
        key.current = null;
        setError('');
        setNames([]);
        setSelected(new Set());
        setFile(null);
        const attempt = ++reading.current;
        if (!chosen) return;
        if (!chosen.name.toLowerCase().endsWith('.zip')) return setError('Выберите ZIP-архив.');
        try {
            const found = await readArchiveTenants(chosen);
            if (attempt !== reading.current) return;
            if (!found.length) return setError(NO_THEMES);
            const repeated = found.find((name, index) =>
                found.some((other, before) => before < index && other.toLowerCase() === name.toLowerCase()),
            );
            if (repeated) return setError(`В архиве повторяется тема ${repeated}`);
            setFile(chosen);
            setNames(found);
            setSelected(new Set(found.filter((name) => !isTaken(name))));
        } catch {
            if (attempt === reading.current) setError(NO_THEMES);
        }
    };

    const toggle = (name: string) => {
        key.current = null;
        setSelected((current) => {
            const next = new Set(current);
            if (next.has(name)) next.delete(name);
            else next.add(name);
            return next;
        });
    };

    const submit = async (event: FormEvent<HTMLFormElement>) => {
        event.preventDefault();
        if (!file || !selected.size) return;
        setBusy(true);
        setError('');
        try {
            key.current ??= crypto.randomUUID();
            await designSystemsApi.importTenants(
                projectId,
                designSystemId,
                file,
                names.filter((name) => selected.has(name)),
                key.current,
            );
            onImported();
        } catch (failure) {
            setError(importErrorText(failure));
            setBusy(false);
        }
    };

    return (
        <div className="catalog-dialog-scrim">
            <section
                className={`create-project-dialog import-themes-dialog is-project ${error ? 'has-error is-negative' : ''}`}
                role="dialog"
                aria-modal="true"
                aria-labelledby="import-themes-title"
                onKeyDownCapture={(event) => {
                    if (event.key === 'Escape' && !busy) onClose();
                    trapDialogTabKey(event);
                }}
            >
                <form onSubmit={submit} noValidate>
                    <div className="create-project-main">
                        <header className="create-project-header">
                            <h1 id="import-themes-title">Импортировать темы</h1>
                        </header>
                        <div className="create-project-details">
                            <label className="create-project-field">
                                <span>Архив тем</span>
                                <input
                                    type="file"
                                    accept=".zip,application/zip"
                                    aria-label="Архив тем"
                                    disabled={busy}
                                    onChange={(event) => void chooseFile(event)}
                                />
                            </label>
                            <Visible when={names.length > 0}>
                                <fieldset className="import-themes-list">
                                    <legend>Темы архива</legend>
                                    {names.map((name) => (
                                        <label key={name} className="import-themes-item">
                                            <input
                                                type="checkbox"
                                                checked={selected.has(name)}
                                                disabled={busy}
                                                onChange={() => toggle(name)}
                                            />
                                            <span>{name}</span>
                                            <Visible when={isTaken(name)}>
                                                <span className="ps-badge">уже есть</span>
                                            </Visible>
                                        </label>
                                    ))}
                                </fieldset>
                            </Visible>
                            <Visible when={Boolean(error)}>
                                <small className="form-error" role="alert">
                                    {error}
                                </small>
                            </Visible>
                            <p className="create-project-hint">
                                Тема получит значения, палитру и профиль из архива. Недостающие токены будут созданы.
                            </p>
                        </div>
                    </div>
                    <footer>
                        <button type="button" className="secondary" onClick={onClose} disabled={busy}>
                            Отмена
                        </button>
                        <button type="submit" className="primary" disabled={busy || !file || !selected.size}>
                            {busy ? 'Импортируем…' : 'Импортировать'}
                        </button>
                    </footer>
                </form>
            </section>
        </div>
    );
};
