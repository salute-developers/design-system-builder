import { choose } from './rendering';
import { useState } from 'react';
import { useLocation, useNavigate, useSearchParams } from 'react-router-dom';

import type { EditorContextKey } from '../api/editorContracts';
import { useVersionList } from '../features/versionJournal/useVersionList';
import { hasPersistedComponentMutation, waitForDraftAutosaveIdle } from '../api/draftAutosaveActivity';
import { StyledSelect } from './Overlay/Overlay';

/** Единственный переключатель временной границы всего редактора. История версий имеет отдельный выбор. */
export const EditorVersionSelect = ({
    context,
    draftId,
    selectedVersion,
    publishedOnly = false,
}: {
    context: EditorContextKey;
    draftId?: string;
    selectedVersion?: string;
    publishedOnly?: boolean;
}) => {
    const [searchParams] = useSearchParams();
    const navigate = useNavigate();
    const location = useLocation();
    const [switching, setSwitching] = useState(false);
    const [error, setError] = useState<string>();
    const [opened, setOpened] = useState(false);
    const { versionId } = context;

    const { versions, loading, error: loadError, reload } = useVersionList(context, draftId, true, opened);

    const requestedVersion = searchParams.get('version');
    const publicationVersion = requestedVersion && requestedVersion !== 'draft' ? requestedVersion : undefined;
    const selectedId =
        versionId ??
        (publicationVersion
            ? (versions.find((item) => item.version === publicationVersion)?.id ?? `version:${publicationVersion}`)
            : undefined);
    const displayVersion = versionId ? selectedVersion : publicationVersion;
    const selectVersion = async (selected: string) => {
        if (selected === (selectedId ?? 'draft')) return;
        setSwitching(true);
        setError(undefined);
        try {
            if (!versionId) {
                await waitForDraftAutosaveIdle(context, 10_000);
                if (hasPersistedComponentMutation(context)) throw new Error('pending component');
            }
            const next = new URLSearchParams(searchParams);
            next.delete('version');
            if (selected === 'draft') next.delete('versionId');
            else next.set('versionId', selected);
            const pathname =
                selected !== 'draft' && location.pathname.endsWith('/settings')
                    ? location.pathname.replace(/\/settings$/, '/colors')
                    : location.pathname;
            navigate({
                pathname: choose(
                    publishedOnly,
                    pathname,
                    `/projects/${context.projectId}/design-systems/${context.designSystemId}`,
                ),
                search: next.toString(),
            });
        } catch {
            setError('Есть несохранённые изменения. Дождитесь сохранения и повторите выбор версии.');
        } finally {
            setSwitching(false);
        }
    };

    const options = [
        ...choose(publishedOnly, [{ value: 'draft', label: 'Черновик' }], []),
        ...[...versions]
            .sort((left, right) => right.sequenceNumber - left.sequenceNumber)
            .map((version) => ({ value: version.id, label: `v${version.version}` })),
    ];
    if (selectedId && !versions.some(({ id }) => id === selectedId)) {
        options.push({
            value: selectedId,
            label: displayVersion
                ? `v${displayVersion}`
                : !opened
                  ? 'Опубликованная версия'
                  : loading
                    ? 'Загрузка версии…'
                    : 'Версия недоступна',
        });
    }
    return (
        <div className="editor-version-selector">
            <StyledSelect
                className="editor-version-select"
                label="Версия редактора"
                value={selectedId ?? 'draft'}
                options={options}
                disabled={switching}
                onOpen={() => setOpened(true)}
                popoverWidth="content"
                onChange={(selected) => void selectVersion(selected)}
            />
            {(error || loadError) && (
                <div className="editor-version-error" role="alert">
                    {error || loadError}
                    <button
                        type="button"
                        onClick={() => {
                            setError(undefined);
                            void reload();
                        }}
                    >
                        Повторить
                    </button>
                </div>
            )}
        </div>
    );
};
