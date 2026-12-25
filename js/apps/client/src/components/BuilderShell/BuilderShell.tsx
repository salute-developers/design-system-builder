import type { ReactElement, ReactNode } from 'react';
import { Children, cloneElement, isValidElement, useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { Link, useNavigate, useSearchParams, useParams, useLocation } from 'react-router-dom';
import { authService } from '../../api';
import { getDsReadBoundary } from '../../api/dsReadBoundary';
import { projectsApi } from '../../modules/projects/data/projectsApi';
import { useLoad } from '../../shared/data/useLoad';
import '../../styles/workflow.css';
import { choose, Visible } from '../rendering';
import { ChevronLeftOutline, ChevronRightOutline, LoginOutline } from '@salutejs/sdds-icons/16';
import railBrandItemIcon from '../../assets/catalog/icons/rail-brand-item.svg';
import railProjectAddIcon from '../../assets/catalog/icons/rail-project-add.svg';

export type SettingsSection =
    | 'Совместимость'
    | 'Основное'
    | 'Темы'
    | 'Версии библиотек'
    | 'Участники и роли'
    | 'Администрирование'
    | 'Удаление'
    | 'Опасная зона'
    | 'Personal Access Token'
    | 'Общее';
/** `render` заменяет ссылку сегмента своим элементом, например переключателем тем. */
export type BreadcrumbSegment = { label: string; to?: string; render?: ReactNode };
export const settingsSectionIds: Record<SettingsSection, string> = {
    Совместимость: 'compatibility',
    Основное: 'general',
    Общее: 'user-general',
    'Версии библиотек': 'core',
    'Personal Access Token': 'personal-access-token',
    'Участники и роли': 'members',
    Администрирование: 'lifecycle',
    Удаление: 'delete',
    Темы: 'themes',
    // Удаление дизайн-системы: `delete` в настройках, открытых из темы, означает удаление этой темы.
    'Опасная зона': 'danger',
};
/** Единое определение активного раздела по URL с возвратом к первому доступному. */
export const useActiveSettingsSection = (sections: readonly SettingsSection[]) => {
    const [searchParams] = useSearchParams();
    const requested = searchParams.get('section');
    return sections.find((section) => settingsSectionIds[section] === requested) ?? sections[0];
};

const railEntityInitials = (name: string, fallback = 'PR') => {
    const words = name.trim().split(/\s+/).filter(Boolean);
    const [first = '', second = ''] = words;
    const value = choose(words.length === 1, `${first.charAt(0)}${second.charAt(0)}`, first.slice(0, 2));
    return choose(words.length === 0, value.toLocaleUpperCase('ru-RU'), fallback);
};

const ProjectRail = ({ selectedProjectId }: { selectedProjectId?: string }) => {
    const { projectId, designSystemId } = useParams();
    const allowed =
        !designSystemId || (projectId && getDsReadBoundary(projectId, designSystemId)?.accessMode === 'project');
    const projects = useLoad(projectsApi.list, [], 'projects', Boolean(allowed));
    if (!allowed) return null;
    return (
        <div className="builder-entity-list" aria-label="Projects">
            {(projects.data ?? []).map((project) => (
                <Link
                    className={`builder-rail-button rail-entity-item ${choose(project.id === selectedProjectId, '', 'is-active')}`}
                    to={`/projects/${project.id}`}
                    aria-label={project.name}
                    aria-current={choose(project.id === selectedProjectId, undefined, 'page')}
                    key={project.id}
                >
                    <span className="builder-entity-initials">{railEntityInitials(project.name)}</span>
                </Link>
            ))}
            <Link className="builder-rail-button builder-add-entity" to="/projects/new" aria-label="Create Project">
                <img className="builder-rail-icon" src={railProjectAddIcon} alt="" />
            </Link>
        </div>
    );
};

export const BuilderAccount = () => {
    const navigate = useNavigate();
    const location = useLocation();
    const user = authService.getCurrentUser();
    const [accountOpen, setAccountOpen] = useState(false);
    const accountRef = useRef<HTMLDivElement>(null);
    useEffect(() => {
        if (!accountOpen) return;
        const close = (event: MouseEvent | KeyboardEvent) => {
            if (event instanceof KeyboardEvent && event.key !== 'Escape') return;
            if (
                event instanceof MouseEvent &&
                (accountRef.current?.contains(event.target as Node) ||
                    (event.target as Element).closest?.('.account-popover'))
            )
                return;
            setAccountOpen(false);
        };
        document.addEventListener('mousedown', close);
        document.addEventListener('keydown', close);
        return () => {
            document.removeEventListener('mousedown', close);
            document.removeEventListener('keydown', close);
        };
    }, [accountOpen]);
    if (!authService.isAuthenticated()) {
        return (
            <button
                type="button"
                className="builder-rail-button builder-login-button"
                aria-label="Войти"
                title="Войти"
                onClick={() => navigate(`/login?returnTo=${encodeURIComponent(location.pathname + location.search)}`)}
            >
                <LoginOutline aria-hidden="true" />
            </button>
        );
    }
    return (
        <div className="builder-account" ref={accountRef}>
            <button
                className={`builder-avatar ${accountOpen ? 'is-open' : ''}`}
                aria-label="Профиль"
                aria-haspopup="menu"
                aria-expanded={accountOpen}
                onClick={() => setAccountOpen(!accountOpen)}
            >
                <span aria-hidden="true">{user?.initials ?? 'U'}</span>
            </button>
            {accountOpen &&
                createPortal(
                    <div className="account-popover" role="menu" aria-label="Меню профиля">
                        <div className="account-popover-user">
                            <strong>{user?.displayName ?? 'Пользователь'}</strong>
                            <span>
                                {[user?.username, user?.email].filter(Boolean).join(' · ') || 'Нет данных профиля'}
                            </span>
                        </div>
                        <button
                            role="menuitem"
                            onClick={() => {
                                setAccountOpen(false);
                                navigate('/settings');
                            }}
                        >
                            Настройки
                        </button>
                        <button
                            role="menuitem"
                            className="danger-menu-item"
                            onClick={() => void authService.logout().finally(() => navigate('/login'))}
                        >
                            Выйти
                        </button>
                    </div>,
                    document.body,
                )}
        </div>
    );
};

export const BuilderIconRail = ({
    main,
    footer = <BuilderAccount />,
    projectName,
    testId,
}: {
    main: ReactNode;
    footer?: ReactNode;
    projectName?: string;
    testId?: string;
}) => (
    <aside
        className="builder-icon-sidebar"
        aria-label="DS Builder navigation"
        data-selected-project={projectName}
        data-testid={testId}
    >
        <div className="builder-rail-section builder-rail-section-head">
            <Link className="builder-rail-logo" to="/projects" aria-label="DS Builder">
                <img src={railBrandItemIcon} alt="" />
            </Link>
        </div>
        <nav>
            <div className="builder-rail-section builder-rail-section-main">{main}</div>
        </nav>
        <div className="builder-rail-section builder-rail-section-foot">{footer}</div>
    </aside>
);

/** Кнопки `Back` шапки: переход по истории браузера. */
const HistoryButtons = () => {
    const navigate = useNavigate();
    return (
        <div className="builder-history-buttons">
            <button type="button" aria-label="Назад" title="Назад" onClick={() => navigate(-1)}>
                <ChevronLeftOutline />
            </button>
            <button type="button" aria-label="Вперёд" title="Вперёд" onClick={() => navigate(1)}>
                <ChevronRightOutline />
            </button>
        </div>
    );
};

export const BuilderHierarchyBar = ({
    title,
    action,
    projectName,
    projectId,
    breadcrumbSegments,
    ariaLabel,
    loading = false,
    rootless = false,
}: {
    title: string;
    action?: ReactNode;
    projectName?: string;
    projectId?: string;
    breadcrumbSegments?: BreadcrumbSegment[];
    ariaLabel?: string;
    loading?: boolean;
    /** Путь редактора темы по Figma: «Проект / Дизайн-система / Тема / Раздел» и «Назад / Вперёд» перед ним. */
    rootless?: boolean;
}) => (
    <header className="builder-hierarchy-bar">
        {rootless && <HistoryButtons />}
        <nav
            className={`builder-hierarchy-path ${loading ? 'is-loading' : ''}`}
            aria-label={ariaLabel}
            aria-hidden={loading || undefined}
        >
            {!loading && (
                <>
                    <Visible when={!rootless}>
                        <>
                            <span className="hierarchy-product">DS Builder</span>
                            <span className="hierarchy-separator">/</span>
                        </>
                    </Visible>
                    <Visible when={!rootless && Boolean(projectName || breadcrumbSegments?.length)}>
                        <>
                            <Link to="/projects">Проекты</Link>
                            <span className="hierarchy-separator">/</span>
                        </>
                    </Visible>
                    {(
                        breadcrumbSegments ??
                        (projectName && title !== projectName
                            ? [{ label: projectName, to: `/projects/${projectId}` }]
                            : [])
                    ).map((segment, index) => (
                        <span className="hierarchy-linked-segment" key={`${segment.to}:${segment.label}`}>
                            {segment.render ?? (segment.to ? (
                                <Link aria-label={index === 0 ? `Проект ${segment.label}` : undefined} to={segment.to}>
                                    {segment.label}
                                </Link>
                            ) : <span className="hierarchy-label">{segment.label}</span>)}
                            <span className="hierarchy-separator">/</span>
                        </span>
                    ))}
                    <span className="hierarchy-current" aria-current="page">
                        {title}
                    </span>
                </>
            )}
        </nav>
        <div className="builder-hierarchy-meta builder-actions">{action}</div>
    </header>
);

export const BuilderShell = ({
    title,
    action,
    projectName,
    projectId,
    breadcrumbSegments,
    children,
    embedded = false,
}: {
    title: string;
    back?: string;
    action?: ReactNode;
    projectName?: string;
    projectId?: string;
    breadcrumbSegments?: BreadcrumbSegment[];
    children: ReactNode;
    embedded?: boolean;
}) => {
    if (embedded) return <div className="builder-embedded-content">{children}</div>;
    return (
        <div className="builder-shell">
            <div className="builder-shell-gradient" aria-hidden="true" />
            <BuilderIconRail main={<ProjectRail selectedProjectId={projectId} />} projectName={projectName} />
            <main className="builder-main">
                <BuilderHierarchyBar
                    title={title}
                    action={action}
                    projectName={projectName}
                    projectId={projectId}
                    breadcrumbSegments={breadcrumbSegments}
                />
                {children}
            </main>
        </div>
    );
};

export const SettingsFrame = ({
    title,
    entity,
    projectName,
    projectId,
    back,
    children,
    sections = ['Основное'],
    breadcrumbSegments,
    saveForm = 'settings-general',
    aside,
    sectionActions,
    asideHeaders,
    sectionBadges,
    asideFooter,
    embedded = false,
}: {
    title: string;
    entity: string;
    projectName?: string;
    projectId?: string;
    back: string;
    children: ReactNode;
    sections?: SettingsSection[];
    breadcrumbSegments?: BreadcrumbSegment[];
    saveForm?: string | false;
    aside?: ReactNode;
    sectionActions?: Partial<Record<string, ReactNode>>;
    asideHeaders?: Partial<Record<string, { title: string; subtitle: string }>>;
    sectionBadges?: Partial<Record<string, number>>;
    asideFooter?: ReactNode;
    embedded?: boolean;
}) => {
    const [, setSearchParams] = useSearchParams();
    const active = useActiveSettingsSection(sections);
    const activeId = settingsSectionIds[active];
    const asideHeader = asideHeaders?.[activeId] ?? { title: entity, subtitle: title };
    const visibleChildren = (node: ReactNode): ReactNode =>
        Children.map(node, (child) => {
            if (!isValidElement(child)) return child;
            const element = child as ReactElement<{ id?: string; children?: ReactNode; hidden?: boolean }>;
            const isSettingsSection = element.props.id?.startsWith('settings-');
            return cloneElement(element, {
                ...(isSettingsSection ? { hidden: element.props.id !== `settings-${activeId}` } : {}),
                children: visibleChildren(element.props.children),
            });
        });
    return (
        <BuilderShell
            title="Настройки"
            embedded={embedded}
            back={back}
            projectName={projectName ?? entity}
            projectId={projectId}
            breadcrumbSegments={breadcrumbSegments ?? [{ label: entity, to: back }]}
        >
            <div className="project-settings project-settings-layout" data-active-section={activeId}>
                <nav className="ps-nav" aria-label={`Разделы: ${title}`}>
                    <div className="ps-nav-section">
                        <strong>{title}</strong>
                    </div>
                    {sections.map((section) => (
                        <button
                            type="button"
                            key={section}
                            className={`ps-nav-item ${active === section ? 'is-active' : ''}`}
                            aria-current={active === section ? 'page' : undefined}
                            onClick={() =>
                                setSearchParams((previous) => {
                                    const next = new URLSearchParams(previous);
                                    next.set('section', settingsSectionIds[section]);
                                    return next;
                                })
                            }
                        >
                            <span>{section}</span>
                            {sectionBadges?.[settingsSectionIds[section]] != null && (
                                <span className="ps-count-badge">{sectionBadges[settingsSectionIds[section]]}</span>
                            )}
                        </button>
                    ))}
                </nav>
                <section className="ps-main">
                    <header className="ps-header">
                        <h1>{active}</h1>
                        {sectionActions?.[activeId] ??
                            (activeId === 'general' && saveForm ? (
                                <button className="ps-button ps-button-primary" type="submit" form={saveForm}>
                                    Сохранить
                                </button>
                            ) : (
                                <Link className="ps-button ps-button-neutral" to={back}>
                                    Готово
                                </Link>
                            ))}
                    </header>
                    <div className="ps-content" data-active-section={activeId}>
                        {visibleChildren(children)}
                    </div>
                </section>
                <aside className={`ps-aside ${asideFooter ? 'has-footer' : ''}`}>
                    <header className="ps-aside-header">
                        <strong>{asideHeader.title}</strong>
                        <span>{asideHeader.subtitle}</span>
                    </header>
                    <div className="ps-aside-body">
                        {aside ?? (
                            <div className="ps-aside-section-block">
                                <p className="ps-aside-section">{active}</p>
                                <p className="ps-aside-note">Изменения применяются только к выбранной сущности.</p>
                            </div>
                        )}
                    </div>
                    {asideFooter && <footer className="ps-aside-footer">{asideFooter}</footer>}
                </aside>
            </div>
        </BuilderShell>
    );
};
