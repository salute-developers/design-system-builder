import { ValidationPage } from './pages/designSystems/ValidationPage';
import type { ReactNode } from 'react';
import { IconsPage } from './modules/icons';
import { UserSettingsPage } from './pages/userSettings/UserSettingsPage';

import { lazy, Suspense, useEffect, useState } from 'react';
import { DocumentationLoading } from './modules/documentation/DocumentationLoading';
const DocumentationPage = lazy(() => import('./modules/documentation/DocumentationPage'));
import {
    BrowserRouter as Router,
    Routes,
    Route,
    Navigate,
    Outlet,
    useLocation,
    useNavigate,
    useParams,
} from 'react-router-dom';

import {
    Home,
    Colors,
    Palette,
    Shapes,
    Typography,
    ComponentsRoute,
    DesignSystemChangesPage,
    DesignSystemVersionsPage,
    Main,
    Login,
} from './pages';

import { authService, designSystemsApi } from './api';
import { AnalyticsConsent } from './analytics/AnalyticsConsent';
import { AnalyticsNavigation } from './analytics/AnalyticsNavigation';
import { getBaseName } from './utils/baseName';
import { DocumentHistoryListener } from './modules/documentation/useDocumentNavigationGuard';
import {
    CreateDesignSystemDialog,
    CreateProjectDialog,
    CreateThemePage,
    DesignSystemPage,
    DesignSystemSettingsPage,
    ProjectPage,
    ProjectSettingsPage,
    ProjectsPage,
} from './pages/workflowPages';

const ProtectedRoute = () => {
    const isAuthenticated = authService.isAuthenticated();
    const location = useLocation();
    const directRead =
        /^\/projects\/[^/]+\/design-systems\/[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}(?:\/themes\/[^/]+(?:\/(?:overview|colors|palette|shapes|typography|components(?:\/[^/]+)?|icons|versions))?)?\/?$/.test(
            location.pathname,
        );
    if (!isAuthenticated && directRead) return <Outlet />;

    return isAuthenticated ? (
        <AnalyticsConsent>
            <AnalyticsNavigation />
            <Outlet />
        </AnalyticsConsent>
    ) : (
        <Navigate to="/login" />
    );
};

const PublicRoute = ({ children }: { children: ReactNode }) => {
    const isAuthenticated = authService.isAuthenticated();

    return !isAuthenticated ? children : <Navigate to="/" />;
};

const ThemeSectionRedirect = ({ to }: { to: string }) => {
    const { search } = useLocation();
    return <Navigate to={`${to}${search}`} replace />;
};

const LegacyThemeRedirect = () => {
    const { designSystemProjectId = '', designSystemName = '' } = useParams();
    const section = useLocation().pathname.split('/').filter(Boolean).slice(3).join('/') || 'colors';
    const navigate = useNavigate();
    const [failed, setFailed] = useState(false);
    useEffect(() => {
        let active = true;
        void designSystemsApi
            .list(designSystemProjectId)
            .then(async (systems) => {
                const matches = systems.filter((system) => system.name === designSystemName);
                if (!active) return;
                if (matches.length !== 1) return navigate(`/projects/${designSystemProjectId}`, { replace: true });
                const system = matches[0];
                const tenants = await designSystemsApi.tenants(designSystemProjectId, system.id);
                if (!active) return;
                navigate(
                    tenants.length === 1
                        ? `/projects/${designSystemProjectId}/design-systems/${system.id}/themes/${tenants[0].id}/${section}`
                        : `/projects/${designSystemProjectId}/design-systems/${system.id}`,
                    { replace: true },
                );
            })
            .catch(() => active && setFailed(true));
        return () => {
            active = false;
        };
    }, [designSystemName, designSystemProjectId, navigate, section]);
    return (
        <div role={failed ? 'alert' : 'status'}>{failed ? 'Не удалось открыть старую ссылку' : 'Перенаправляем…'}</div>
    );
};

function App() {
    return (
        <Router basename={getBaseName()}>
            <DocumentHistoryListener />
            <Routes>
                <Route
                    path="/login"
                    element={
                        <PublicRoute>
                            <Login />
                        </PublicRoute>
                    }
                />
                <Route path="/" element={<ProtectedRoute />}>
                    <Route path="settings" element={<UserSettingsPage />} />
                    <Route path="projects" element={<ProjectsPage />}>
                        <Route path="new" element={<CreateProjectDialog />} />
                    </Route>
                    <Route path="projects/:projectId" element={<ProjectPage />}>
                        <Route path="design-systems/new" element={<CreateDesignSystemDialog />} />
                    </Route>
                    <Route path="projects/:projectId/settings" element={<ProjectSettingsPage />} />
                    <Route path="projects/:projectId/icons" element={<IconsPage />} />
                    <Route path="projects/:projectId/design-systems/:designSystemId" element={<DesignSystemPage />} />
                    <Route
                        path="projects/:projectId/design-systems/:designSystemId/documentation"
                        element={<ThemeSectionRedirect to="design.md" />}
                    />
                    <Route
                        path="projects/:projectId/design-systems/:designSystemId/documentation/design.md"
                        element={
                            <Suspense fallback={<DocumentationLoading />}>
                                <DocumentationPage />
                            </Suspense>
                        }
                    />
                    <Route
                        path="projects/:projectId/design-systems/:designSystemId/settings"
                        element={<DesignSystemSettingsPage />}
                    />
                    <Route
                        path="projects/:projectId/design-systems/:designSystemId/themes/new"
                        element={<CreateThemePage />}
                    />
                    <Route
                        path="projects/:projectId/design-systems/:designSystemId/themes/:tenantId"
                        element={<Main />}
                    >
                        <Route index element={<ThemeSectionRedirect to="colors" />} />
                        <Route path="overview" element={<ThemeSectionRedirect to="../colors" />} />
                        <Route path="palette" element={<Palette />} />
                        <Route path="colors" element={<Colors />} />
                        <Route path="shapes" element={<Shapes />} />
                        <Route path="typography" element={<Typography />} />
                        <Route path="components/:componentName?" element={<ComponentsRoute />} />
                        <Route path="icons" element={<IconsPage embedded />} />
                        <Route path="changes" element={<DesignSystemChangesPage />} />
                        <Route path="versions" element={<DesignSystemVersionsPage />} />
                        <Route path="validation" element={<ValidationPage />} />
                        <Route path="settings" element={<DesignSystemSettingsPage embedded />} />
                    </Route>
                    <Route path="/" element={<Main />}>
                        <Route index element={<Navigate to="/projects" replace />} />
                        <Route path=":designSystemProjectId" element={<Home />}>
                            <Route index element={<Navigate to="/projects" replace />} />
                        </Route>
                    </Route>
                    <Route
                        path=":designSystemProjectId/:designSystemName/:designSystemVersion/*"
                        element={<LegacyThemeRedirect />}
                    />
                </Route>
            </Routes>
        </Router>
    );
}

export default App;
