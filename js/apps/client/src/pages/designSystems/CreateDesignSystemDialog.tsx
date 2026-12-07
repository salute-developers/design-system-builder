import { Link, useNavigate, useOutletContext, useSearchParams } from 'react-router-dom';
import { authService, type ProjectDto } from '../../api';
import { any, choose, Visible } from '../../components/rendering';
import { can } from '../../features/projectPermissions';
import { useCreateDesignSystem } from './useCreateDesignSystem';
import { ImportDesignSystemForm } from './ImportDesignSystemForm';

/** Данные страницы проекта, которые получает окно, открытое поверх неё дочерним маршрутом. */
export interface ProjectOutletContext {
    project: ProjectDto;
}

/** Окно создания или импорта (`?mode=import`) дизайн-системы поверх страницы проекта. */
export const CreateDesignSystemDialog = () => {
    const { project } = useOutletContext<ProjectOutletContext>();
    return <ProjectCreateDialog key={JSON.stringify([project.id, authService.getUserKey()])} project={project} />;
};

const ProjectCreateDialog = ({ project }: ProjectOutletContext) => {
    const projectId = project.id;
    const navigate = useNavigate();
    const [searchParams] = useSearchParams();
    const denied = any(project.status !== 'active', !can(project.effectiveRole, 'designSystems:write'));
    const importing = can(project.effectiveRole, 'designSystems:import') && searchParams.get('mode') === 'import';
    const content = () => {
        if (denied)
            return (
                <form onSubmit={(event) => event.preventDefault()}>
                    <header>
                        <h1 id="create-design-system-title">Нет доступа</h1>
                        <p>
                            {project.status === 'active'
                                ? 'Попросите владельца проекта предоставить право создания дизайн-систем.'
                                : 'Проект архивирован. Попросите владельца восстановить проект.'}
                        </p>
                    </header>
                    <footer>
                        <Link className="primary" to={`/projects/${projectId}`}>
                            Закрыть
                        </Link>
                    </footer>
                </form>
            );
        if (importing)
            return (
                <ImportDesignSystemForm
                    projectId={projectId}
                    projectName={project.name}
                    onImported={(result) => navigate(`/projects/${projectId}/design-systems/${result.designSystemId}`)}
                />
            );
        return <CreateForm project={project} />;
    };
    return (
        <div className="catalog-dialog-scrim">
            <section
                className={`create-design-system-dialog ${choose(importing && !denied, '', 'is-import')}`}
                role="dialog"
                aria-modal="true"
                aria-labelledby="create-design-system-title"
            >
                {content()}
            </section>
        </div>
    );
};

const CreateForm = ({ project }: ProjectOutletContext) => {
    const projectId = project.id;
    const navigate = useNavigate();
    const form = useCreateDesignSystem(projectId, project.name, (id) => {
        navigate(`/projects/${projectId}/design-systems/${id}/settings?section=core&onboarding=1`);
    });
    const { name, setName, locked, error, submit } = form;
    return (
        <form onSubmit={submit} noValidate>
            <header>
                <h1 id="create-design-system-title">Создать дизайн-систему</h1>
                <p>Дизайн-система будет создана внутри проекта {project.name}.</p>
            </header>
            <label className="create-design-system-field">
                <span>Название</span>
                <input
                    name="name"
                    value={name}
                    onChange={(event) => setName(event.target.value)}
                    required
                    maxLength={255}
                    autoComplete="off"
                    placeholder="Название дизайн-системы"
                    readOnly={locked}
                />
            </label>
            <p id="create-design-system-status" role="status" className="create-design-system-status">
                {form.status}
            </p>
            <Visible when={Boolean(error)}>
                <p id="create-design-system-error" role="alert">
                    {error}
                </p>
            </Visible>
            <Visible when={form.releases.length > 0}>
                <label className="create-design-system-field">
                    Совместимый Compose Core
                    <select
                        id="compose-core-options"
                        aria-describedby="create-design-system-error create-design-system-status"
                        value={form.selected}
                        disabled={locked}
                        onChange={(event) => form.select(event.target.value)}
                    >
                        {form.releases.map((release) => (
                            <option key={release.id} value={release.id}>
                                {release.version}
                            </option>
                        ))}
                    </select>
                </label>
            </Visible>
            <Visible when={Boolean(form.searchAction)}>
                <button
                    type="button"
                    className="core-search"
                    aria-controls="compose-core-options create-design-system-status"
                    disabled={!form.canSearch}
                    onClick={form.search}
                >
                    {form.searchAction}
                </button>
            </Visible>
            <footer>
                <Visible when={form.canRestart}>
                    <button type="button" className="secondary" onClick={form.restart}>Начать заново</button>
                </Visible>
                <Link className="secondary" to={`/projects/${projectId}`} onClick={form.cancel}>
                    Отмена
                </Link>
                <button
                    type="submit"
                    className="primary"
                    aria-describedby="create-design-system-status create-design-system-error"
                    disabled={form.submitDisabled}
                >
                    {form.submitLabel}
                </button>
            </footer>
        </form>
    );
};
