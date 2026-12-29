import type { CSSProperties, ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { type DesignSystemDto, type ProjectDto } from '../../api';
import { CardMenu } from '../../components/Catalog/Catalog';
import { all, choose, Visible } from '../../components/rendering';
import { can } from '../../features/projectPermissions';
import { useArchiveExport } from '../../modules/designSystems/application/archiveTransfer';
import { downloadDesignSystemArchive } from '../../modules/designSystems/application/downloadDesignSystemArchive';
import { formatThemeCount } from '../../modules/designSystems/domain/designSystem';
import emptyDesignSystemPreviewImage from '../../assets/catalog/empty-design-system-preview.svg';

export const DesignSystemCard = ({
    projectId,
    system,
    role,
}: {
    projectId: string;
    system: DesignSystemDto;
    role: ProjectDto['effectiveRole'];
}) => {
    const themePreviews = system.themePreviews ?? [];
    const tenantCount = system.tenantCount ?? 0;
    const exporting = useArchiveExport(() => downloadDesignSystemArchive(projectId, system));

    return (
        <article className="catalog-card clickable-card">
            <Link className="catalog-card-link" to={`/projects/${projectId}/design-systems/${system.id}`}>
                <div className="catalog-cover catalog-cover-design-system">
                    <div
                        className="catalog-tiles is-design-system"
                        data-count={Math.min(themePreviews.length, 4)}
                        data-testid="design-system-preview"
                    >
                        {choose<ReactNode>(
                            Boolean(themePreviews.length),
                            <img
                                className="catalog-empty-cover"
                                src={emptyDesignSystemPreviewImage}
                                alt=""
                            />,
                            themePreviews.slice(0, 4).map((theme) => (
                                <div
                                    className="catalog-tile is-filled"
                                    key={theme.tenantId}
                                    style={{ '--catalog-entity-color': theme.preview.accentLight } as CSSProperties}
                                >
                                    <strong>{theme.name}</strong>
                                    <span>Тема</span>
                                </div>
                            )),
                        )}
                    </div>
                </div>
                <div className="catalog-body">
                    <h2>{system.name}</h2>
                    <p className="catalog-meta">{formatThemeCount(tenantCount)}</p>
                </div>
            </Link>
            <Visible when={can(role, 'designSystems:write')}>
                <CardMenu
                    label={system.name}
                    settingsTo={`/projects/${projectId}/design-systems/${system.id}/settings`}
                    deleteTo={`/projects/${projectId}/design-systems/${system.id}/settings?section=danger`}
                    canDelete
                    actions={choose(
                        all(can(role, 'designSystems:export'), tenantCount > 0),
                        [],
                        [{ label: exporting.label, onSelect: exporting.run, disabled: exporting.busy }],
                    )}
                />
            </Visible>
        </article>
    );
};
