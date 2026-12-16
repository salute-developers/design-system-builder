import type { IssueRepairAccess } from '../../../../features/coreCompatibility/coreAssignmentRemoval';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useLocation } from 'react-router-dom';

import { previewSelection, useComponentData } from '../../../../hooks';
import { DesignSystem, Config, Theme } from '../../../../controllers';
import { SegmentButtonItem } from '../../../../components';
import { ComponentEditorPreview, type StoryArgs } from '../ComponentEditorPreview';
import type { PreviewPlatform, PreviewPlatformOption } from '../ComponentEditorPreview/PreviewEnvironmentBar';
import { ComponentInspector, combinationTitle } from '../ComponentInspector';
import type { StructureAccess } from '../ComponentStructure';

import { Root } from './ComponentEditor.styles';
import { componentPreviewRequest, modeList, resolveComponentPreview } from './ComponentEditor.utils';
import { useReportEditorFocus } from '../../../../features/aiChat/EditorFocusContext';

interface ComponentEditorProps {
    compatibility?: IssueRepairAccess;
    compatibilityError?: string;
    onCompatibilityReload?: () => void;
    designSystem: DesignSystem;
    theme: Theme;
    configs?: Config[];
    updated: object;
    /** Платформы компонента для меню панели окружения превью. */
    platforms: PreviewPlatformOption[];
    onPlatformSelect: (platform: PreviewPlatform) => void;
    onConfigUpdate: () => void;
    /** Выбор открытой конфигурации компонента. */
    onConfigurationSelect?: (configurationId: string | undefined) => void;
    /** Структурные операции вкладки «Структура»; без них вкладки нет. */
    structure?: StructureAccess;
    /** Догрузка компонента по маршруту: нужна выбору стиля вложенного компонента. */
    onLoadComponent?: (route: string) => Promise<void>;
    /** Только просмотр: значения свойств видны, но не правятся; выбор вариаций и превью доступны. */
    readOnly?: boolean;
}

export const ComponentEditor = (props: ComponentEditorProps) => {
    const { designSystem, theme, configs, updated, platforms, onPlatformSelect, onConfigUpdate } = props;
    const { onConfigurationSelect, structure, onLoadComponent } = props;

    const config = configs?.[0];

    // Сочетание вариаций: имя вариации → id стиля. Его рисует превью и редактирует инспектор.
    const [selection, setSelection] = useComponentData(config);
    // Превью рисует невыбранные вариации стилями по умолчанию: выбор в «Variants» задаёт источник правки инспектора.
    const previewArgs = useMemo(() => (config ? previewSelection(config, selection) : selection), [config, selection]);

    const previewValues = config?.getVariations().flatMap((variation) => {
        const name = variation.getName();
        const styleId = previewArgs[name];
        if (typeof styleId !== 'string') return [];
        return [{ variation: name, value: variation.getStyle(styleId)?.getName(), styleId }];
    });
    useReportEditorFocus(
        config
            ? {
                  component: {
                      name: config.getName(),
                      id: config.getComponentId(),
                      appearanceId: config.getConfigurationId(),
                      selectedValues: previewValues?.filter(
                          ({ variation, styleId }) => selection[variation] === styleId,
                      ),
                      previewDefaults: previewValues?.filter(
                          ({ variation, styleId }) => selection[variation] !== styleId,
                      ),
                  },
              }
            : undefined,
    );
    // Аргументы story: значения живут в превью, инспектор показывает их в «Variants».
    const [storyArgs, setStoryArgs] = useState<StoryArgs>();

    const location = useLocation();
    const preview = useMemo(() => componentPreviewRequest(location.state), [location.state]);
    const [themeMode, setThemeMode] = useState<SegmentButtonItem>(
        () => modeList.find((item) => item.value === preview?.mode) ?? modeList[0],
    );

    // INFO: Переход из «Доступности» цветовых токенов выбирает только стиль пары: инспектор правит этот стиль. Эффект
    // объявлен после `useComponentData` и применяется поверх пустого выбора, который хук выставляет при загрузке.
    // Запрос перехода остаётся в `location.state`, поэтому он применяется один раз на компонент: перечитывание
    // конфигурации после сохранения не сбрасывает выбор, сделанный уже после перехода.
    const appliedPreview = useRef<{ preview: object; key: string }>();
    useEffect(() => {
        const target = config && preview ? resolveComponentPreview(config, preview) : undefined;
        if (!config || !preview || !target) {
            return;
        }
        const key = `${config.getPlatform()}:${config.getName()}`;
        if (appliedPreview.current?.preview === preview && appliedPreview.current.key === key) {
            return;
        }
        appliedPreview.current = { preview, key };
        setSelection({ [target.variationName]: target.styleID });
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [config, preview]);
    // Адрес назначения стабилен при повторном чтении отчёта: оно не сбрасывает выбор пользователя.
    const problemQuery = new URLSearchParams(location.search);
    const problem =
        problemQuery.get('section') === 'style'
            ? props.compatibility?.report.items.find(
                  (item) =>
                      item.issueId === problemQuery.get('issueId') &&
                      item.location.appearanceId === config?.getConfigurationId(),
              )
            : undefined;
    const issueId = problem?.issueId;
    const appliedIssue = useRef<string>();
    // Эффект применяется после defaults хука useComponentData, включая первое открытие по URL.
    useEffect(() => {
        if (appliedIssue.current === issueId) return;
        appliedIssue.current = issueId;
        if (!config || !problem) return;
        const styleIds = problem.location.styleIds;
        const target: Record<string, string> = {};
        for (const variation of config.getVariations()) {
            const style = variation.getStyles()?.find((item) => styleIds.includes(item.getID()));
            if (style) target[variation.getName()] = style.getID();
        }
        setSelection(target);
    }, [config, issueId, problem, setSelection]);
    // Стабильная ссылка: от неё зависит пересборка payload Compose-превью.
    const resolveStyleReference = useCallback(
        (reference: string) => designSystem.resolveComposeStyleReference(reference),
        [designSystem],
    );
    // eslint-disable-next-line react-hooks/exhaustive-deps
    const relatedConfigs = useMemo(() => new Map<string, Config>(), [designSystem, updated]);

    // INFO: Выключенный флаг (`pilled`) и вариация без стиля — отсутствие аргумента, а не значение.
    const onSelectionChange = useCallback(
        (name: string, styleID: string | undefined) =>
            setSelection((current) => {
                const next = { ...current };
                if (styleID === undefined) delete next[name];
                else next[name] = styleID;
                return next;
            }),
        [setSelection],
    );

    if (!config) {
        return null;
    }

    return (
        <Root className="component-workbench">
            <ComponentEditorPreview
                theme={theme}
                config={config}
                args={previewArgs}
                designSystem={designSystem}
                relatedConfigs={relatedConfigs}
                themeModeList={modeList}
                themeMode={themeMode}
                onUpdateThemeMode={setThemeMode}
                title={combinationTitle(config, previewArgs)}
                platforms={platforms}
                onPlatformSelect={onPlatformSelect}
                resolveStyleReference={resolveStyleReference}
                onStoryArgsChange={setStoryArgs}
                onLoadComponent={onLoadComponent}
            />
            <ComponentInspector
                config={config}
                designSystem={designSystem}
                theme={theme}
                updated={updated}
                selection={selection}
                themeMode={themeMode.value === 'light' ? 'light' : 'dark'}
                onSelectionChange={onSelectionChange}
                onConfigUpdate={onConfigUpdate}
                storyArgs={storyArgs}
                onConfigurationSelect={onConfigurationSelect}
                structure={structure}
                onLoadComponent={onLoadComponent}
                readOnly={props.readOnly}
                compatibility={props.compatibility}
                compatibilityError={props.compatibilityError}
                onCompatibilityReload={props.onCompatibilityReload}
            />
        </Root>
    );
};
