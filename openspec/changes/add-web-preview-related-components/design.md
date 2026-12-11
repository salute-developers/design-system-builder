## Контекст

Web-превью рисует компонент в iframe web-плагина (plasma, `packages/sdds-preview-web-plugin`). Story плагина
получает связанные компоненты (`relatedComponents.Avatar`, `relatedComponents.Chip`) из записей `payload.styles`,
которые клиент собирает функцией `collectRelatedConfigs` по связям компонента в данных ДС: `deps` и родителям
по `compose`. Сами данные связанных компонентов `EditorSectionData` дочитывает при открытии компонента по тем же
связям.

После `version-core-entities-and-preview` маршрут `component-deps` в контексте ДС
(`SelectedComponentDependenciesTable`) отдаёт:

- `compose` — только из `core_release_component_dependencies` выбранного Core-релиза; у релиза из web-меты их нет,
  потому что web-мета не содержит `dependencies`;
- `reuse` — только при назначении оформления ДС (`component_reuse_configs`) или ссылке стиля родителя на ребёнка.

Поэтому для ДС без таких назначений `AvatarGroup → Avatar`, `ChipGroup → Chip`, `Tabs → TabItem` пропадают, и
превью ломается. Генератор пакета (`js/cli/src/component-source.ts`, `generator/generate.ts`) берёт `compose` из
своего `web-adapter.json` и `reuse` не использует: связи `component-deps` нужны только превью.

## Цели / Вне целей

**Цели:**

- вернуть рабочее web-превью компонентов со связанными компонентами без изменения границ Core и ДС;
- сделать web-плагин источником того, какие компоненты нужны его story;
- сохранить работу со сборками плагина, которые поле ещё не присылают.

**Вне целей:**

- изменение `component-deps`, Core-релизов, валидации меты и миграций `ds-service`;
- передача `dependencies` в web-мете генератором;
- Compose-превью: Compose-плагин получает вложенность из своей меты и не меняется;
- реализация правки плагина: она выполняется в plasma по этим требованиям.

## Решения

### Связанные компоненты объявляет плагин в `describe`

Описание компонента получает необязательное `relatedComponents: string[]`. Плагин строит его из списка компонентов,
которые рисуют story компонента, и из `compose` своего `web-adapter.json` в обе стороны. Поле объединяет все story
компонента: смена story не требует дочитывать данные ДС.

Альтернативы:

- **отдавать `reuse` из общего `component_deps`** в `SelectedComponentDependenciesTable`. Отклонено: противоречит
  решению `version-core-entities-and-preview`, что смешанный `component_deps` не заменяет выбранную границу, и
  возвращает в чтение ДС данные, нужные только превью;
- **вложенность Core из web-меты** (`dependencies` с `reuse`). Отклонено: валидация меты и
  `core_release_component_dependencies` допускают только `compose`, источника связей `reuse` в генераторе нет, а
  изменение затронуло бы мету, CLI, миграцию и релиз генератора;
- **список в `preview-plugin.json`**. Отклонено: манифест описывает сборку и выбор плагина, а состав story
  относится к описанию компонента, которое клиент уже запрашивает перед payload.

### Данные ДС остаются вторым источником

Клиент объединяет `relatedComponents` описания со связями `deps` и родителями по `compose`. Это сохраняет поведение
со сборками плагина без поля и с ДС, где связи ещё приходят из данных. Повторы убираются по имени компонента.

### Догрузка компонентов по именам и порядок отправки payload

Сейчас `ComposePreviewFrame` запрашивает `describe` по `payload.component.id`, то есть одновременно с первым
payload. Область превью получает `componentId` отдельно от payload (`ComposePreviewSlot` → запрос хоста →
`ComposePreviewFrame`), поэтому web-описание запрашивается до сборки payload, а область показывает загрузку.

Догрузка использует существующий путь выбора вложенного стиля: `ComponentEditor` уже получает `onLoadComponent`
(`useDesignSystem.loadComponent` → `ThemeEditorSession.loadComponent` → `EditorSectionData.loadComponent`), который
читает компонент вне активного раздела, не перечитывает загруженное и встаёт в общую очередь чтений. Новых методов
сессии и данных раздела не нужно. `ComponentEditorPreview` получает `onLoadComponent` и после ответа `describe`:

- компонент, которого нет в индексе компонентов ДС (`designSystem.getComponentsData()`), считается отсутствующим;
- компонент из индекса без конфигураций (`hasConfiguration`) догружается через `onLoadComponent` один раз; если и после
  чтения конфигураций нет, он тоже отсутствующий;
- payload собирается, только когда догрузка закончилась и отсутствующих нет; иначе область показывает причину с
  именами компонентов.

Если описание не пришло (`describe` завершился ошибкой), payload собирается по данным ДС, как до изменения, а область
показывает ошибку описания.

```mermaid
sequenceDiagram
    participant P as ComponentEditorPreview
    participant W as Web-плагин
    participant S as onLoadComponent
    P->>W: sdds.preview.describe(componentId, storyId)
    W-->>P: description { relatedComponents }
    P->>S: компоненты из индекса ДС без конфигураций
    S-->>P: обновлённая модель ДС
    alt все компоненты есть в ДС
        P->>W: sdds.preview.payload(styles со связанными)
        W-->>P: result success
    else компонента нет в ДС
        P-->>P: причина в области превью, payload не отправляется
    end
```

### Ошибка плагина вместо падения отрисовки

Плагин проверяет, что для каждого связанного компонента story в `styles` есть стили, и иначе отвечает
`related_component_missing`. Это защищает от хоста старой версии и от расхождения описания с payload: вместо
React #130 пользователь видит имя отсутствующего компонента.

## Программное проектирование

```ts
// js/apps/client/src/composePreview/types.ts
export interface PreviewComponentDescription {
    protocolVersion: 1;
    componentId: string;
    storyId: string;
    properties: PreviewExamplePropertyDescription[];
    stories?: PreviewStoryDescription[];
    /** Компоненты, стили которых нужны story компонента в `styles`. */
    relatedComponents?: string[];
}

// js/apps/client/src/composePreview/relatedConfigs.ts
export const collectRelatedConfigs: (
    designSystem: DesignSystem,
    config: Config,
    cache?: Map<string, Config>,
    describedNames?: readonly string[],
) => Config[];

// js/apps/client/src/composePreview/ComposePreviewHost.tsx, ComposePreviewFrame.tsx
export interface ComposePreviewHostRequest {
    // …прежние поля
    /** Компонент, который описывает `describe` до первого payload; payload имеет приоритет. */
    componentId?: string;
}
export interface ComposePreviewFrameProps {
    // …прежние поля
    componentId?: string;
}
// ComposePreviewSlotProps получает то же поле `componentId`.

// js/apps/client/src/pages/components/features/ComponentEditorPreview/ComponentEditorPreview.tsx
interface ComponentEditorPreviewProps {
    // …прежние поля
    /** Догрузка компонента ДС по маршруту: связанные компоненты из описания web-плагина. */
    onLoadComponent?: (route: string) => Promise<void>;
}
```

## Риски / Компромиссы

- [Описание плагина расходится с story] → плагин строит список из того же реестра story и `web-adapter.json`,
  тесты плагина сверяют список с компонентами, которые рисуют story; ошибка `related_component_missing` делает
  расхождение видимым.
- [Лишнее ожидание перед первым payload] → первый payload ждёт ответа `describe`, который раньше шёл параллельно;
  дочитываются только компоненты без конфигураций, кеш `EditorSectionData` переиспользуется.
- [В ДС нет связанного компонента] → превью не строится, как и до `version-core-entities-and-preview`, но с
  понятной причиной вместо падения.

## Миграция и совместимость

Поле необязательное, протокол остаётся версии 1. Порядок выкладки: клиент можно выкладывать до плагина — без поля
он работает по `deps`, как сейчас, и превью `AvatarGroup`, `ChipGroup`, `Tabs` остаётся сломанным до публикации
новой сборки плагина. После публикации сборки с полем превью восстанавливается без изменения данных. Откат —
возврат клиента: сборка плагина с полем работает со старым клиентом, который поле игнорирует.
