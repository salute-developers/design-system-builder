## 1. Зависимости отмены

- [x] 1.1 Сверить источники `DraftChangeRevertResult.DependencyConflict`, `canRemoveCreated`, валидаторы и внешние ключи без каскада в миграциях ds-service; по итогу заменить реализации по модулям общим поиском по внешним ключам и обновить раздел 5 `design.md` и сценарии дельты
- [x] 1.2 Добавить в `backend-kt/ds-service/core` порт `DraftChangeRevertDependents`, свойство `DraftChangeHandler.tables` с `DraftChangeTables` (заполняет `ExposedDraftChangeHandler`) и открытые `TransactionCommitChecks.run` (была `internal`) и `clear`
- [x] 1.3 Реализовать `ForeignKeyRevertDependents` в `feature-design-systems/data`: граф ссылок по каталогу PostgreSQL, созданные участники → ссылающиеся изменения, восстанавливаемые ссылки → удаления в черновике, только адреса с изменением в черновике
- [x] 1.4 Передать реализации `DraftChangeRevertDependents` из DI в `ExposedDraftChangeRepository` (`DesignSystemsModule`) вместе с общим поиском; проверить сборку DI в `runtime` и `backend-kt/app`

## 2. Расчёт и отмена выбора в ds-service

- [x] 2.1 Добавить в `feature-design-systems` модели `JournalRevertSelection` и `JournalRevertSelectionPlan` с отпечатком состава и методы `planSelection` и `revertSelection` в `DraftChangeRepository`
- [x] 2.2 Реализовать `JournalSelectionPlanner` с портом `JournalSelectionSubjects`: перевод действий в участников с путями и сопоставление адреса с видимым действием после политик видимости, включая скрытые редакции
- [x] 2.3 Добавить пробный режим `JournalRevertGuard.probe`: `TransactionCommitChecks.run` до `ROLLBACK TO`, после отката `TransactionCommitChecks.clear`, сброс `clearResolvedSubjectReads()` и `DraftRevertBatch`; мутация всегда откатывается; возвращаются затронутые адреса или отказ
- [x] 2.4 Добавить в `revertInOrder` отмену участника по набору путей через `revertFields` с правилом полной отмены из раздела 4 `design.md`; исключить частичных участников `token-value` из пакетного пути `revertJournalValues`
- [x] 2.5 Реализовать замыкание: пакетный запрос `DraftChangeRevertDependents` по всем новым участникам шага, затем проба; пределы десяти шагов, 2 000 действий и 20 000 участников; отказ пробы → `blockedReason`, `NotFound` → `DRAFT_CHANGED` по разделу 3 `design.md`; отпечаток состава
- [x] 2.6 Реализовать `revertSelection`: блокировка, проверка `draftId` и `draftRevision`, повтор замыкания, сверка отпечатка (`409 REVERT_SELECTION_STALE`), `revertJournalSubjects` под `JournalRevertGuard` с разрешённым составом
- [x] 2.7 Добавить `planSelection` через `TransactionRunner.rollback` с явным отказом `400 historical_version_read_only` для опубликованной версии и `executeSelection` с ключом повторяемости по нормализованному телу в `RevertDraftChangesUseCase`; порядок проверок запроса из `design.md`
- [x] 2.8 Добавить маршруты `POST /changes/revert-selection/preview` и `POST /changes/revert-selection` в `JournalSelectionRoutes`: DTO запроса и ответа, строгий разбор, чтение тела с ограничением 2 МиБ без загрузки большего тела в память
- [x] 2.9 Модульные тесты `JournalSelectionPlanner` и `RevertDraftChangesUseCase` на подменённых портах: замыкание, пути, пределы, отпечаток, проверка выбора, права, опубликованная версия, откат расчёта, повторяемость; разбор тела маршрутов — в интеграционном тесте 4.3

## 3. Контракты API

- [x] 3.1 Обновить `backend-kt/ds-service/runtime/src/main/resources/openapi/documentation.yaml` и `backend-kt/ds-service/contracts/route-manifest.json` для двух маршрутов
- [x] 3.2 Обновить `OpenApiDocumentResourceTest` и проверку манифеста маршрутов по канонической таблице

## 4. Интеграционные тесты PostgreSQL

- [x] 4.1 `JournalSelectionRevertPostgresIntegrationTest` (категория `IntegrationTest`): созданный цветовой токен с поздними правками значений, созданный стиль типографики с поздней правкой, ссылка свойства компонента на созданный токен, «Выбрать всё» по разделу с исключениями и по всем разделам; производное затрагивание, скрытая редакция и цепочка — в модульных тестах планировщика
- [x] 4.2 Тест частичных действий на значении типографики: выбран один из двух параметров — второй сохраняется; выбраны оба — значение отменено целиком и восстановлено
- [x] 4.3 Тесты отказов на PostgreSQL: `DRAFT_CHANGED` после расчёта и для неизвестного идентификатора, `REVERT_SELECTION_STALE`, повтор с тем же ключом и с другим телом, неизменность журнала после расчёта, неверные тела и предел 2 МиБ, `403` без права записи; `REVERT_SELECTION_TOO_LARGE`, одиннадцать независимых зависимостей за один шаг и `historical_version_read_only` — в модульных тестах
- [ ] 4.4 Тест перечня отказов: каждый разрешаемый отказ из раздела 5 `design.md` (включая созданный токен со значениями, палитру в пакетном пути и отложенные ключи вариаций) проходит через отмену выбора с `blockedReason: null`, каждый неустранимый даёт `blockedReason` в расчёте и тот же отказ в команде
- [ ] 4.5 Тест производительности (категория `IntegrationTest`) на отдельном наборе: (а) 200 самостоятельных действий значений без зависимостей — один шаг замыкания; (б) раздел цветов из 1 000 действий, где 50 созданных токенов имеют по две отдельные правки значений и 10 пакетов задевают палитру — два шага; 20 прогонов каждого случая, p95 расчёта и команды не больше 3 секунд

## 5. Клиент

- [x] 5.1 Добавить DTO выбора и расчёта в `js/apps/client/src/api/journalActionContracts.ts` и методы `planSelectionRevert` и `revertSelection` в `versionJournalRepository` с ключом повторяемости
- [x] 5.2 Добавить хук `useJournalSelection`: режимы `ids` и `filter`, пределы 200, три состояния «Выбрать всё», счётчик по сводке, сброс при смене фильтра и снимка
- [x] 5.3 Расширить `useJournalRevert` подтверждением вида `selection`: ожидание автосохранения до расчёта, загрузка, ошибка с повтором, `blockedReason`, `422`, отправка команды с редакцией и отпечатком расчёта, обработка `REVERT_SELECTION_STALE`, одна сверка после команды, очистка выбора
- [x] 5.4 Добавить в `VersionJournalPages` флажки строк с подписями и «Выбрать всё» с частичным состоянием на общем `components/Checkbox` в одной колонке, «Выбрано: N изменений» в живой области; кнопка отмены в подробностях при непустом выборе отменяет выбор с подписью одной строки или «Отменить выбранные»; прежние кнопки раздела и черновика не менять; не показывать в версии и режиме чтения
- [x] 5.5 Добавить в окно подтверждения прокручиваемый список всех связанных изменений «Будет отменено вместе с выбранным» с заголовком, разделом и автором и разделы из `affectedSources` вне выбранного фильтра
- [x] 5.7 Подписывать автора `system` и пустого автора «Системное изменение» в подробностях и в списке связанных изменений через справочник имён авторов `listProjectActorLabels`; тест vitest
- [x] 5.6 Тесты vitest для репозитория, `useJournalSelection`, `useJournalRevert` и страницы журнала по сценариям спецификации

## 6. Локальные проверки

- [x] 6.1 `cd backend-kt && ./gradlew build -x integrationTest`: сборка, Detekt, Spotless и модульные тесты; интеграционные тесты запускаются в 7.1
- [x] 6.2 `cd js/apps/client && npm test` и `cd js && npm run build`
- [x] 6.3 `tools/verify fast --change add-journal-multi-select-revert --base origin/dev`

## 7. Внешние проверки

- [ ] 7.1 [внешняя проверка] Запустить интеграционные тесты раздела 4 с `JAVA_TOOL_OPTIONS=-Dapi.version=1.44`: все тесты пройдены, порог 4.5 выполнен, Docker доступен (отсутствие Docker — провал проверки)
- [ ] 7.2 [внешняя проверка] Локальный стек `./setup-local.sh`: в журнале выбрать создание токена размера без его поздних правок, через Playwright убедиться, что окно показывает эти правки в списке «Будет отменено вместе с выбранным», подтвердить и проверить, что они исчезли из журнала, а прочие изменения остались
