import { Visible } from '../../components/rendering';
import type { ReactElement } from 'react';
import { IconSettingsOutline } from '@salutejs/plasma-icons';
import { FileTextOutline } from '@salutejs/sdds-icons/16';
import { IconColorSwatchOutline } from '../../icons';
import { TyGlyph } from '../../components/TyGlyph';
import { Separator, StyledIconButton } from '../../pages/Main.styles';
import railColors from '../../assets/catalog/icons/rail-colors.svg';
import railTypography from '../../assets/catalog/icons/rail-typography.svg';
import railShapes from '../../assets/catalog/icons/rail-corner-radius.svg';
import railComponents from '../../assets/catalog/icons/rail-components.svg';
import railChanges from '../../assets/catalog/icons/rail-changes.svg';
import railVersions from '../../assets/catalog/icons/rail-versions.svg';

export const editorSectionLabels: Record<string, string> = {
    palette: 'Палитра',
    colors: 'Цветовые токены',
    typography: 'Типографика',
    shapes: 'Отступы, радиусы и тени',
    components: 'Компоненты',
    documentation: 'Документация',
    icons: 'Иконки',
    changes: 'Журнал изменений',
    versions: 'Версии',
    validation: 'Валидация',
    settings: 'Настройки дизайн-системы',
};

const railLabels: Record<string, string> = {
    ...editorSectionLabels,
    changes: 'Изменения дизайн-системы',
    versions: 'Версии дизайн-системы',
};

/** Один порядок, набор и оформление кнопок для редакторов темы и документации. */
export const EditorRailItems = ({
    activeSection,
    onNavigate,
    hasTheme = true,
    hasComponents = true,
    publicView = false,
    settingsAvailable = true,
    settingsDisabled = false,
    navigationDisabled = false,
    hasCompatibilityProblems = false,
}: {
    activeSection: string;
    onNavigate: (section: string) => void;
    hasTheme?: boolean;
    hasComponents?: boolean;
    publicView?: boolean;
    settingsAvailable?: boolean;
    settingsDisabled?: boolean;
    navigationDisabled?: boolean;
    hasCompatibilityProblems?: boolean;
}) => {
    const labels: Record<string, string> = {
        ...railLabels,
        validation: hasCompatibilityProblems ? 'Валидация, есть проблемы совместимости' : 'Валидация',
    };
    const image = (source: string) => <img className="builder-rail-icon" src={source} alt="" />;
    const button = (section: string, icon: ReactElement) => (
        <StyledIconButton
            key={section}
            className={`builder-rail-button ${activeSection === section ? 'is-active' : ''}`}
            data-testid={`editor-nav-${section}`}
            selected={activeSection === section}
            aria-current={activeSection === section ? 'page' : undefined}
            aria-label={labels[section]}
            title={railLabels[section]}
            disabled={navigationDisabled || (section === 'settings' && settingsDisabled)}
            onClick={() => onNavigate(section)}
        >
            {icon}
        </StyledIconButton>
    );
    return (
        <>
            <Visible when={hasTheme}>
                <>
                    {button('palette', <IconColorSwatchOutline size="xs" color="inherit" />)}
                    {button('colors', image(railColors))}
                    {button('typography', image(railTypography))}
                    {button('shapes', image(railShapes))}
                    <Visible when={hasComponents}>{button('components', image(railComponents))}</Visible>
                </>
            </Visible>
            <Visible when={!publicView}>{button('documentation', <FileTextOutline />)}</Visible>
            <Visible when={hasTheme}>
                <>
                    {button(
                        'icons',
                        <svg
                            width="16"
                            height="16"
                            viewBox="0 0 16 16"
                            fill="none"
                            stroke="currentColor"
                            strokeWidth="1.25"
                            strokeLinejoin="round"
                            aria-hidden="true"
                        >
                            <circle cx="4" cy="4" r="2.6" />
                            <path d="m12 1 1 2 2.2.3-1.6 1.6.4 2.1-2-1-2 1 .4-2.1-1.6-1.6L11 3Z" />
                            <path d="M4 14.8 1.5 12a1.7 1.7 0 0 1 2.5-2.3A1.7 1.7 0 0 1 6.5 12Z" />
                            <path d="m12 9 3 5.5H9Z" />
                        </svg>,
                    )}
                    <Visible when={!publicView}>
                        <>
                            <Separator />
                            {button('changes', image(railChanges))}
                            {button(
                                'validation',
                                <>
                                    <TyGlyph name="warning" />
                                    <Visible when={hasCompatibilityProblems}>
                                        <span className="core-rail-danger-dot" aria-hidden="true" />
                                    </Visible>
                                </>,
                            )}
                        </>
                    </Visible>
                    {button('versions', image(railVersions))}
                </>
            </Visible>
            <Visible when={settingsAvailable && !publicView}>
                {button('settings', <IconSettingsOutline size="xs" color="inherit" />)}
            </Visible>
        </>
    );
};
