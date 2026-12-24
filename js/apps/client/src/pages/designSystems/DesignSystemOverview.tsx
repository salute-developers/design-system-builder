import { useState } from 'react';
import { getDsReadBoundary } from '../../api/dsReadBoundary';
import { authService } from '../../api/authService';
import { Link, Navigate, useParams, useSearchParams } from 'react-router-dom';
import { designSystemsApi, projectsApi } from '../../api';
import { State } from '../../components/Catalog/Catalog';
import { all, any, Visible } from '../../components/rendering';
import { can } from '../../features/projectPermissions';
import { useLoad } from '../../shared/data/useLoad';

export const DesignSystemPage = () => {
    const { projectId = '', designSystemId = '' } = useParams();
    const [selection] = useSearchParams();
    return <DesignSystemOverview key={JSON.stringify([projectId, designSystemId, selection.toString()])} />;
};

/** Публикация и неизвестный режим заново разрешаются до использования вложенных кешей. */
const DesignSystemOverview = () => {
    const { projectId = '', designSystemId = '' } = useParams();
    const [selection] = useSearchParams();
    const versionKey = selection.toString();
    const [resolveBoundary] = useState(() => {
        const current = getDsReadBoundary(projectId, designSystemId);
        return any(versionKey, current?.accessMode !== 'project', current?.versionId);
    });
    const system = useLoad(
        (signal) => designSystemsApi.get(projectId, designSystemId, signal, resolveBoundary ? 0 : 30_000),
        [projectId, designSystemId, versionKey],
        resolveBoundary ? undefined : `system:${projectId}:${designSystemId}`,
    );
    const boundary = getDsReadBoundary(projectId, designSystemId);
    const publicRead = boundary?.accessMode === 'public';
    const project = useLoad(
        (signal) => projectsApi.get(projectId, signal),
        [projectId],
        `project:${projectId}`,
        all(!publicRead, any(system.data, boundary?.accessMode === 'project')),
    );
    const themes = useLoad(
        (signal) => designSystemsApi.tenants(projectId, designSystemId, signal, boundary?.versionId, 'api'),
        [projectId, designSystemId, versionKey, boundary?.versionId],
        undefined,
        Boolean(system.data),
    );
    const navigation = publicRead ? {} : { projectId, back: `/projects/${projectId}` };
    const projectName = project.data?.name ?? system.data?.projectName ?? '';

    if (any(project.error, system.error, themes.error))
        return (
            <>
                <State
                    text="Не удалось загрузить Design System"
                    title="Дизайн-система"
                    {...navigation}
                    projectName={project.data?.name}
                    kind="system"
                    retry={() => {
                        // Сохраняем уже разрешённую публикацию при повторе запроса тем.
                        if (themes.error) {
                            void themes.reload();
                            return;
                        }
                        void project.reload();
                        void system.reload();
                    }}
                />
                {!authService.isAuthenticated() && (
                    <Link
                        to={`/login?returnTo=${encodeURIComponent(window.location.pathname + window.location.search)}`}
                    >
                        Войти
                    </Link>
                )}
            </>
        );
    const waitingForProject = all(!publicRead, !project.data);
    if (waitingForProject || !system.data || !themes.data)
        return (
            <State
                text="Открываем дизайн-систему…"
                title="Дизайн-система"
                {...navigation}
                projectName={project.data?.name}
                kind="system"
            />
        );
    if (system.data.isTechnical)
        return (
            <State
                text="Дизайн-система недоступна"
                title="Дизайн-система"
                {...navigation}
                projectName={projectName}
                kind="system"
            />
        );
    const root = `/projects/${projectId}/design-systems/${designSystemId}`;
    const first = themes.data[0];
    if (first) {
        const version = boundary?.versionId;
        const section = version ? `colors?versionId=${encodeURIComponent(version)}` : 'colors';
        return <Navigate replace to={`${root}/themes/${first.id}/${section}`} />;
    }
    const role = project.data?.effectiveRole ?? 'viewer';
    const writable = all(!publicRead, !boundary?.versionId, project.data?.status === 'active');
    if (all(writable, can(role, 'tenants:write'))) {
        return <Navigate replace to={`${root}/themes/new`} />;
    }
    return (
        <State title={system.data.name} text="Тем пока нет" {...navigation} projectName={projectName} kind="system">
            <Visible when={!publicRead}>
                <Link
                    className="builder-button"
                    to={{ pathname: `${root}/documentation/design.md`, search: versionKey }}
                >
                    Документация
                </Link>
            </Visible>
        </State>
    );
};
