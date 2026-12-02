## Why

После `version-core-entities-and-preview` чтение `component-deps` в контексте дизайн-системы отдаёт связи `reuse` только при назначениях оформлений ДС, а связи `compose` — только из выбранного Core-релиза. Web-релизы Core, зарегистрированные из меты web-плагина, связей `compose` не содержат. Клиент собирает связанные компоненты превью по этим связям, поэтому в payload не попадают стили `Avatar`, `Chip`, `TabItem`: превью `AvatarGroup` и `ChipGroup` падает с React #130, а `Tabs` рисуется без общих переменных `TabItem`.

Связи нужны только превью: генератор пакета берёт `compose` из своего `web-adapter.json`, а `reuse` не использует. Набор компонентов, которые рисует story, точно знает сам web-плагин. Поэтому источником связанных компонентов превью становится описание компонента от плагина, а не данные Core или ДС; решение `version-core-entities-and-preview` о границах вложенности не меняется.

## What Changes

- Описание компонента `sdds.preview.description` протокола 1 получает необязательное поле `relatedComponents: string[]`: имена компонентов, стили которых нужны story компонента в `payload.styles`. Поле обратно совместимо: хост без поддержки его игнорирует, плагин без поддержки его не присылает.
- Клиент `js/apps/client` для web-превью получает описание до сборки payload, догружает данные ДС для имён из `relatedComponents` и добавляет их стили в `styles`. Связи `deps` и родители по `compose` остаются дополнительным источником, пока опубликованы сборки плагина без поля.
- Клиент не отправляет payload, пока связанные компоненты из описания не прочитаны. Если компонента из `relatedComponents` нет в дизайн-системе, область превью показывает причину вместо отправки payload.
- Web-плагин превью (репозиторий plasma, `packages/sdds-preview-web-plugin`) объявляет `relatedComponents` для своих story и при отсутствии связанного компонента в payload отвечает понятной ошибкой вместо падения отрисовки. Правка плагина выполняется в plasma и в этом Change фиксируется только требованиями к протоколу и поведению.

## Capabilities

### New Capabilities

Нет.

### Modified Capabilities

- `web-preview-plugin`: описание компонента содержит `relatedComponents`; плагин отвечает ошибкой `related_component_missing`, если связанного компонента story нет в `styles`.
- `component-preview-composition`: связанные компоненты web-превью определяются описанием плагина и дополняются зависимостями ДС; payload ждёт их загрузки; отсутствие компонента в ДС показывается причиной.

## Impact

- `js/apps/client`: `composePreview/types.ts` и `session.ts` (тип и проверка описания), `composePreview/relatedConfigs.ts` и `webPreview.ts` (набор связанных конфигов), `ComposePreviewSlot`/`ComposePreviewHost`/`ComposePreviewFrame` (`describe` до первого payload), `pages/components/features/ComponentEditor` и `ComponentEditorPreview` (догрузка через существующий `onLoadComponent`, порядок `describe` → загрузка → payload, сообщение об отсутствии). Тесты рядом с изменённой логикой.
- `backend-kt`: без изменений. Маршруты, схема, миграции, `component-deps` и Core-релизы не меняются; JSON Schema payload в `backend-kt/preview/contract` не меняется, описание компонента в контракте не описано.
- `frontend-kt`: без изменений.
- `js/cli`: без изменений, версия генератора не поднимается.
- Внешняя зависимость: новая сборка web-плагина из plasma с полем `relatedComponents`, опубликованная на стенде; до её публикации клиент работает по `deps`, как сейчас.
