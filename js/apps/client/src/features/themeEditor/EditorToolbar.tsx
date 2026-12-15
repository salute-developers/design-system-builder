import type { ComponentProps, ReactNode } from 'react';
import { EditorVersionSelect } from '../../components/EditorVersionSelect';
import { McpLinkButton } from '../../components/McpLinkButton';
import { Visible } from '../../components/rendering';
import { Button } from '../../pages/versionJournal/VersionJournalPages.styles';

/** Общие действия дизайн-системы во всех разделах редактора. */
export const EditorToolbar = ({
    context,
    draftId,
    selectedVersion,
    publishedOnly,
    status,
    mcpVersion,
    onToggleAssistant,
    onOpenChanges,
    changesDisabled = false,
    journalTotal,
    journalCountError,
}: ComponentProps<typeof EditorVersionSelect> & {
    status?: ReactNode;
    mcpVersion?: string;
    onToggleAssistant?: () => void;
    onOpenChanges: () => void;
    changesDisabled?: boolean;
    journalTotal: number;
    journalCountError?: boolean;
}) => (
    <div className="editor-version-actions">
        {status}
        <EditorVersionSelect
            context={context}
            draftId={draftId}
            selectedVersion={selectedVersion}
            publishedOnly={publishedOnly}
        />
        <Visible when={!!mcpVersion}>
            <McpLinkButton
                projectId={context.projectId}
                designSystemId={context.designSystemId}
                version={mcpVersion!}
            />
        </Visible>
        <Visible when={!!onToggleAssistant}>
            <Button type="button" onClick={onToggleAssistant}>
                ИИ-ассистент
            </Button>
        </Visible>
        <Visible when={!publishedOnly}>
            <Button
                className="primary editor-changes-button"
                type="button"
                style={{ gap: 6 }}
                disabled={changesDisabled}
                onClick={onOpenChanges}
            >
                Изменения
                <Visible when={!journalCountError && journalTotal > 0}>
                    <span aria-hidden="true">·</span>
                    <span>{journalTotal}</span>
                </Visible>
            </Button>
        </Visible>
    </div>
);
