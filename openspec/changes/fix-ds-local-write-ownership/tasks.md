## 1. Предикаты принадлежности

- [x] 1.1 `ComponentOwnershipQueries`: `linkedComponentIds(p)`, `linkedPropertyIds(p)`, `linkedPlatformParamIds(p)`; наборы данных дизайн-системы (`writableAppearanceIds`, `writableVpvIds`, `writableIpvIds`, `writableCombinationIds` и производные) — на них; `writableComponentIds`, `writablePropertyIds`, `writablePlatformParamIds` остаются для каталога; помощники без вызовов после правки (`writablePlatformParam` и другие) удаляются
- [x] 1.2 `ComponentOwnership`: предикаты данных дизайн-системы на новых наборах; `linkedComponent`, `linkedProperty`, `linkedPlatformParam`, `canUseProperty`, `canUsePlatformParam`, `canUseDependency`, `linkedComponentIds(p, admin)`

## 2. Вызовы данных дизайн-системы

- [x] 2.1 `EditorSupport.writableAppearance`, `ExposedAppearanceRepository` (оформления, оси оформления, значения осей), `AppearanceEditorConfigurationOperations.createAppearance`
- [x] 2.2 `ExposedPropertyValueRepository` (значения в вариациях и инвариантах)
- [x] 2.3 `ExposedStyleCombinationRepository` (пересечения и участники)
- [x] 2.4 `ExposedComponentModelRepository`: привязки свойств к вариациям, платформенные поправки значений, приватные `canWritePlatformParam`, `canWriteVpv`, `canWriteIpv`
- [x] 2.5 `ExposedComponentReuseConfigRepository.createAccessible`
- [x] 2.6 Поиск по `writableComponentIds`, `writableComponent`, `canWriteProperty`, `writableProperty`, `writablePlatformParam`, `canWriteDependency`: остались только вызовы каталога

## 3. Тесты и проверки

- [x] 3.1 Интеграционный HTTP-тест: два проекта с общим компонентом, участник проекта A без роли глобального администратора. Проходят: `PUT /appearances/{id}/property-values`, `PATCH` значений в вариации и инварианте, создание пересечения стилей и участника, платформенной поправки, привязки свойства к вариации (`POST /property-variations`), конфигурации переиспользования, оформления (`POST /appearances/new`), оси оформления (`POST /appearances/{id}/axes`), дублирование оформления. Отвечают `404` без изменений (проверка строк через SQL): запись в дизайн-систему проекта B, значение компонента без связи с дизайн-системами проекта A, `PATCH /catalog/components/{id}` и `PATCH /catalog/properties/{id}`. Отдельно — компонент, подключённый к глобальной дизайн-системе
- [x] 3.2 Существующие интеграционные тесты принадлежности (`DsServiceHttpPostgresIntegrationTest`, `AppearanceEditorHttpPostgresIntegrationTest`, `VariationAxesHttpPostgresIntegrationTest`, `ComponentEditorBundleHttpPostgresIntegrationTest`) и `verifyFast`; проверка Strictacode бэкенда
- [x] 3.3 `openspec validate fix-ds-local-write-ownership --strict`, независимое ревью изменения с кодом

## 4. Ревью PR

- [x] 4.1 Ссылка на вложенное оформление: при отсутствии связи `reuse` в `component_deps` `StyleReferenceWriter.resolve` требует права записи каталога родительского компонента (прежнее правило), иначе `422 reference_dependency_missing`; интеграционный тест (отказ без связи, сохранение по существующей связи, каталог не меняется; свой компонент ссылается на общий и связь добавляется); код `reference_dependency_missing` в сообщениях клиента
