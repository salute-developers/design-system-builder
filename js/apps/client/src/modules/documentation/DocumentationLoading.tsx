import { FileTextOutline } from '@salutejs/sdds-icons/16';
import { useLocation, useSearchParams } from 'react-router-dom';
import { authService } from '../../api/authService';
import { BuilderHierarchyBar, BuilderIconRail } from '../../components/BuilderShell/BuilderShell';
import { PanelSkeleton } from '../../components/tokenWorkspace/TokenWorkspace';
import { EditorRailItems } from '../../features/themeEditor/EditorRailItems';
import { MainItems } from '../../pages/Main.styles';
import { isComponentEditorEnabled } from '../../utils';
import './documentation.css';

export const DocumentationContentLoading = () => (
    <div className="document-loading" role="status" aria-label="Загрузка документации" aria-busy="true">
        <PanelSkeleton part="tree" />
    </div>
);

/** Лёгкая оболочка доступна до загрузки Markdown-редактора и данных документа. */
export const DocumentationLoading = () => {
    const [search] = useSearchParams();
    const location = useLocation();
    const themeId = search.get('themeId');
    const navigation = location.state as { hasComponents?: boolean; blockingCount?: number } | null;
    return (
        <div className="builder-shell document-shell">
            <div className="builder-shell-gradient" aria-hidden="true" />
            <BuilderIconRail
                testId="editor-rail"
                main={
                    <MainItems>
                        <EditorRailItems
                            activeSection="documentation"
                            hasTheme={!!themeId}
                            hasComponents={isComponentEditorEnabled() && navigation?.hasComponents !== false}
                            settingsAvailable={authService.isAuthenticated()}
                            hasCompatibilityProblems={!!navigation?.blockingCount}
                            navigationDisabled
                            onNavigate={() => undefined}
                        />
                    </MainItems>
                }
            />
            <main className="builder-main document-main">
                <BuilderHierarchyBar title="Документация" rootless />
                <div className="document-workspace">
                    <aside className="document-files" aria-label="Файлы документации">
                        <header className="tw-tree-header">
                            <h2 className="tw-tree-header-title">Документация</h2>
                        </header>
                        <button className="is-active" aria-current="page" disabled>
                            <FileTextOutline />
                            <span>DESIGN.md</span>
                        </button>
                    </aside>
                    <section className="document-center" aria-label="Документ DESIGN.md">
                        <DocumentationContentLoading />
                    </section>
                </div>
            </main>
        </div>
    );
};
