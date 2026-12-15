import type { DraftChangeDto } from './editorContracts';

export type JournalSource = 'themes' | 'palette' | 'colors' | 'typography' | 'sizes' | 'components' | 'documentation';

export interface JournalMutationOriginDto {
    tokenId: string;
    tenantId: string;
    platform: 'web' | 'ios' | 'android';
    mode: 'light' | 'dark';
}

export interface JournalActionDto {
    actionId: string;
    grouped: boolean;
    origins?: JournalMutationOriginDto[];
    entityType: string;
    entityId: string;
    path: string | null;
    sources: JournalSource[];
    actorId: string | null;
    changedAt: string;
    operation: DraftChangeDto['operation'];
    subject: Record<string, unknown>;
    preview?: { path: string; before: unknown; after: unknown; label?: string | null } | null;
    revertPaths?: string[] | null;
    parameterLabel?: string | null;
    relatedSubject?: { entityType: string; entityId: string; subject: Record<string, unknown> } | null;
}

export interface JournalReadContext {
    designSystemId: string;
    version?: string;
    versionId?: string;
    draftId?: string;
    draftRevision?: number;
}

export interface JournalActionPageDto {
    items: JournalActionDto[];
    context: JournalReadContext;
    snapshot: string;
    nextCursor?: string | null;
    summary?: {
        total: number;
        sources: Record<JournalSource, number>;
        affectedSources?: JournalSource[] | null;
    } | null;
}

export interface JournalActionDetailsDto {
    actionId: string;
    items: DraftChangeDto[];
    context: JournalReadContext;
    snapshot: string;
    fingerprint: string | null;
    nextCursor?: string | null;
}
