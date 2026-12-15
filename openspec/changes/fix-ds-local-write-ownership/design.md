## Context

`ComponentOwnership` (`backend-kt/ds-service/feature-components/.../data/ComponentOwnership.kt`) строит SQL-предикаты принадлежности. Для участника без роли глобального администратора набор `writableComponentIds(p)` в `ComponentOwnershipQueries` — компоненты с активной связью с дизайн-системой проекта `p` за вычетом `foreignComponents(p)`: компонентов, связанных с дизайн-системой другого проекта или без проекта. На этом наборе построены `writableComponent`, `writableProperty`, `writablePlatformParam` и производные `writableAppearanceIds`, `writableVpvIds`, `writableIpvIds`, `writableCombinationIds`.

Таблицы делятся на два класса:

- общий каталог, без `design_system_id`: `components`, `properties`, `property_platform_params`, `component_deps`, `states`, `state_sets`, `property_supported_states`;
- данные одной дизайн-системы, с `design_system_id`: `appearances`, `appearance_variations`, `appearance_variation_values`, `appearance_combinations` и участники, `variations`, `styles`, `property_variations`, `variation_property_values`, `invariant_property_values`, `style_combinations` и участники, `variation_platform_param_adjustments`, `invariant_platform_param_adjustments`, `component_style_references` и стили ссылок, `component_reuse_configs`.

Запрет `foreignComponents` осмыслен только для первого класса: правка общего описания затронула бы чужие проекты. Для второго класса он ошибочен. Вариации и стили уже переведены на право записи в дизайн-систему (`ownVariations`, требование «Вариации ограничены дизайн-системой», тест `a project owner manages axes of the own design system although the component is shared with a foreign one`), остальные данные дизайн-системы — нет.

## Goals / Non-Goals

**Goals:**

- Участник с правом записи в дизайн-систему проекта меняет все её данные по компонентам, подключённым к дизайн-системам проекта, независимо от других проектов.
- Общий каталог и чужие дизайн-системы защищены как раньше.

**Non-Goals:**

- Права глобального администратора, проектные роли и авторизация шлюза.
- Запись в оформления скрытых компонентов (все связи удалены): сейчас она недоступна и остаётся недоступной.
- Добавление недостающего `design_system_id` в Kotlin-объекты `AppearanceVariationValuesTable`, платформенных поправок, `ComponentStyleReferenceStylesTable`, `AppearanceCombinationsTable` (от него зависит проверка системы запроса в `scope()`) — отдельная задача.

## Decisions

1. **Отдельный набор для данных дизайн-системы.** В `ComponentOwnershipQueries` вводится `linkedComponentIds(p)` — компоненты с активной связью с дизайн-системой проекта, доступной на запись (нынешний `writableComponents(p)` без вычитания `foreignComponents`), и производные `linkedPropertyIds(p)` (свойства этих компонентов) и `linkedPlatformParamIds(p)` (платформенные имена этих свойств). Предикаты данных дизайн-системы (`writableAppearance`, `writableAppearanceVariation`, `writableAppearanceVariationValue`, `writableStyleCombination`, `writableStyleCombinationMember`, `writablePropertyVariation`, `writableVariationPropertyValue`, `writableInvariantPropertyValue`, `writableVariationAdjustment`, `writableInvariantAdjustment` и наборы `writable*Ids` для них) строятся на этих наборах и по-прежнему требуют `writableDs(p)` для дизайн-системы записи.
   - Альтернатива — убрать `foreignComponents` из `writableComponentIds` целиком. Отклонена: открыла бы правку общего каталога (`PATCH /catalog/components/{id}`, свойства, платформенные имена, зависимости) и сломала бы проверку `sharedMutation` в `DsServiceHttpPostgresIntegrationTest`.

2. **Смешанные проверки разделяются по смыслу.** Операция над данными дизайн-системы ссылается на запись каталога (свойство значения, платформенное имя поправки, зависимость конфигурации переиспользования), но не меняет её. Поэтому проверка ссылки — «запись каталога относится к компоненту из `linkedComponentIds`», а не «запись каталога доступна на изменение». Для этого в `ComponentOwnership` добавляются `linkedComponent`, `linkedProperty`, `linkedPlatformParam` (предикаты) и `canUseProperty`, `canUsePlatformParam`, `canUseDependency`, `linkedComponentIds(p, admin)` (проверки по id). Ими заменяются `canWriteProperty`, `writableProperty`, `writablePlatformParam`, `writableComponent`, `writableComponentIds(p, admin)` и `canWriteDependency` в вызовах, которые пишут данные дизайн-системы:
   - `EditorSupport.writableAppearance` (все операции редактора оформления: оси, значения осей, значения свойств, порядок состояний, восстановление, дублирование);
   - создание, изменение и удаление оформлений, осей оформления и значений осей в `ExposedAppearanceRepository`, создание оформления в `AppearanceEditorConfigurationOperations`;
   - значения свойств в вариациях и инвариантах (`ExposedPropertyValueRepository`);
   - пересечения стилей и их участники (`ExposedStyleCombinationRepository`);
   - привязки свойств к вариациям и платформенные поправки (`ExposedComponentModelRepository`);
   - создание конфигурации переиспользования (`ExposedComponentReuseConfigRepository`): родитель и дочерний компонент зависимости должны входить в `linkedComponentIds`.

   Вызовы, которые пишут каталог, не меняются: `ExposedComponentRepository` (компонент), создание, изменение и удаление свойств и платформенных имён в `ExposedComponentModelRepository`, `ExposedComponentDependencyRepository`.

3. **Чужая дизайн-система закрыта прежним условием.** Каждый предикат данных дизайн-системы сохраняет `writableDs(p)` (дизайн-системы с `project_id = p`) для строки, которую меняет, поэтому запись в дизайн-систему другого проекта и в глобальную дизайн-систему (`project_id IS NULL`) по-прежнему не находит строку и отвечает `404`. `foreignComponents` включал и связи с глобальными дизайн-системами, поэтому изменение снимает запрет и для компонентов, подключённых к ним. Требование активной связи сохраняется, скрытые компоненты не открываются (требование «Скрытый компонент остаётся доступным для чтения»: право записи не расширяется).

4. **Привязки свойств к вариациям — данные дизайн-системы.** С V14 у `property_variations` есть `design_system_id`, привязка создаётся по системному пути (`POST /property-variations`). Сценарий «Клиент пытается удалить общую сущность» требования «Общая модель компонента не входит в версии дизайн-системы» перечисляет её среди прежних публичных `DELETE` (как и вариацию, тоже ставшую данными дизайн-системы); его смысл — отсутствие публичного удаления, оно сохраняется, поэтому требование не меняется.

5. **Ссылочная целостность — вне изменения.** Создание платформенной поправки не сверяет, что платформенное имя относится к свойству значения, а создание привязки — что свойство и вариация относятся к одному компоненту. Так было и раньше; изменение расширяет только набор допустимых компонентов своего проекта и в чужие дизайн-системы не пускает. Сверка — отдельной задачей.

6. **Связь компонентов при ссылке на вложенное оформление.** Сохранение значения `component_style` со ссылкой (`StyleReferenceWriter.write`) добавляет в общий каталог `component_deps` связь `reuse` родителя и дочернего компонента, если её нет. Новая строка видна всем проектам, поэтому это запись каталога: при отсутствии связи `StyleReferenceWriter.resolve` требует права изменять каталог родительского компонента (родитель в `writableComponentIds(p, admin)`: без связей с другими проектами либо глобальный администратор) и иначе отказывает `422 reference_dependency_missing` до записи значения. Это прежнее правило: до изменения запись значения требовала того же от родителя, а цель ссылки — только права чтения, поэтому свой компонент по-прежнему ссылается на общий и связь добавляется. Существующая связь каталог не меняет, и ссылка по ней сохраняется участником проекта. Клиент показывает отказ сообщением, как другие коды проверки ссылки.
   - Альтернатива — хранить связь в пределах дизайн-системы. Отклонена для релизной правки: `component_deps` читают каталог, генератор и конфигурации переиспользования.
   - Импорт конфигурации (`component-config/import`) тоже добавляет связи `reuse` и проверяет только право записи в дизайн-систему. Так было и до изменения, его проверки не менялись; выравнивание — отдельной задачей.

7. **Наборы состояний.** Запись значения с новым сочетанием состояний может вставить строку в `state_sets` (каталог, дедупликация по составу). Это уже происходит для компонентов без чужих связей и ничего не меняет в существующих записях; поведение сохраняется.

## Risks / Trade-offs

- [Участник проекта A меняет значения в своей дизайн-системе по компоненту, которым пользуется проект B] → данные принадлежат дизайн-системе A, у B свои оформления и значения; общий каталог закрыт.
- [Пропущенный вызов останется с прежним запретом] → интеграционный тест проходит по маршрутам каждого класса операций (значения, пересечения и участники, поправки, привязки свойств, оформления, оси, дублирование, конфигурации переиспользования), а поиск по `writableComponentIds`, `writableComponent`, `canWriteProperty`, `writableProperty`, `writablePlatformParam`, `canWriteDependency` после правки оставляет только вызовы каталога.
- [Название `writable*` у предикатов данных дизайн-системы сохраняется] → смысл фиксируется комментарием у `linkedComponentIds`; переименование не входит в изменение, чтобы не раздувать релизную правку.

## Migration Plan

Миграций нет. Изменение выезжает вместе с бэкендом; откат — откат версии `ds-service`.
