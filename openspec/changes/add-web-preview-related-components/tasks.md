## 1. Контракт описания компонента

- [x] 1.1 Добавить необязательное поле `relatedComponents?: string[]` в `PreviewComponentDescription` (`js/apps/client/src/composePreview/types.ts`) и проверку его формы при разборе описания (`session.ts`): не список непустых строк — описание несовместимо; тест в `session.test.ts`

## 2. Набор связанных компонентов

- [x] 2.1 Расширить `collectRelatedConfigs` (`composePreview/relatedConfigs.ts`) именами из описания: объединение с `deps` и родителями по `compose` без повторов, сам компонент и компоненты без данных в ДС пропускаются
- [x] 2.2 Передать имена из описания в `assembleWebPreviewPayload` (`composePreview/webPreview.ts`)
- [x] 2.3 Тесты `relatedConfigs`: связь только в описании, только в `deps`, в обоих источниках, родитель по `compose`, имя самого компонента, компонент без данных в ДС

## 3. Описание до первого payload

- [x] 3.1 Передать `componentId` из `ComposePreviewSlot` через запрос хоста в `ComposePreviewFrame`; `describe` запрашивается по `payload.component.id`, а без payload — по `componentId`
- [x] 3.2 Тест `ComposePreviewFrame`: без payload и с `componentId` отправляется `describe`, а payload — нет

## 4. Порядок describe → загрузка → payload

- [x] 4.1 Передать `onLoadComponent` из `ComponentEditor` в `ComponentEditorPreview`
- [x] 4.2 В `ComponentEditorPreview` монтировать область web-плагина до первого payload с `componentId`, ждать описание и догружать через `onLoadComponent` связанные компоненты из индекса ДС без конфигураций; payload собирать с `describedRelated` только после окончания загрузки; при ошибке `describe` собирать payload по данным ДС
- [x] 4.3 Если связанного компонента нет в индексе ДС или у него нет конфигураций после чтения, не отправлять payload и показывать в области превью причину с именами; сбой чтения показывать отдельной причиной; ошибку описания учитывать только для её компонента; область web-плагина не размонтировать, пока нет payload
- [x] 4.4 Тесты `ComponentEditorPreview.web.test.tsx`: payload не собирается до описания и загрузки связанного компонента, после загрузки содержит его стили, при отсутствии компонента показывается причина, описание без поля и ошибка описания работают по `deps`; сбой чтения, ошибка описания прежнего компонента, смена story без повторного чтения, чтение прежнего компонента после переключения

## 5. Проверки

- [x] 5.1 `cd js && npm run build` и тесты клиента для `composePreview` и `ComponentEditorPreview`
- [x] 5.2 `tools/verify fast --change add-web-preview-related-components`
- [x] 5.3 Независимое read-only review по процессу DS Builder и исправление blocking-замечаний
- [x] 5.4 `tools/verify full --change add-web-preview-related-components`
- [ ] 5.5 [внешняя проверка] На локальном контуре с локальным web-плагином (`VITE_WEB_PREVIEW_PLUGIN_URL`), который присылает `relatedComponents`, превью `AvatarGroup`, `ChipGroup` и `Tabs` в ДС без назначений `reuse` строится без ошибки, payload содержит стили `Avatar`, `Chip`, `TabItem`; превью компонента, связанного с отсутствующим в ДС компонентом, показывает причину
