## 1. ds-service: форма значения типографики

- [x] 1.1 `TypographyPlatformValues.storedForm(value)`: объект или массив из одного объекта → массив из одного объекта, иначе `null`; `objectOf` разбирает строку с JSON-объектом или массивом; модульные тесты на строку, строковый JSON, число, пустой массив, два элемента, элемент не-объект и на `write` поверх строкового значения
- [x] 1.2 Поле `valueProvided` (по умолчанию `true`) в `TokenValueWrite`: `command.valuePresent` в `UpdateTokenValueUseCase`, `value != null` в `CreateTokenValueUseCase`
- [x] 1.3 `TypographyTokenValueWritePolicy` в `feature-themes` (только токены `typography` с переданным не-`null` значением, отказ `INVALID_TOKEN_VALUE` с адресом `<tokenId>:<platform>`), регистрация в `ThemesModule`
- [x] 1.4 Интеграционный тест на PostgreSQL: `PATCH` строкой — `400`, значение и ревизия прежние; `PATCH` объектом — хранится массив; `PATCH` только `paletteId` — не отклоняется; `POST` строкой — `400`; строковое значение `spacing` принимается
- [x] 1.5 Описать отказ `INVALID_TOKEN_VALUE` для типографики у `POST`/`PATCH /token-values` в `ds-service/runtime/src/main/resources/openapi/documentation.yaml`

## 2. ai-assistant: события, пустой ответ, ход после отказа, промпт

- [x] 2.1 Поле `write` в `ChatEvent.ToolFinished` и `tool_result` (`ChatWire`) из `toolbox.isWrite`; тесты `ChatWire` и `RunChatTurnUseCaseTest`
- [x] 2.2 Пустой или пробельный текст модели — `error` с `empty_reply` и русским `message`, без `message` и без сообщения в истории; тест
- [x] 2.3 Ход после `approved: false`: повтор той же операции (подготовленные аргументы без `baseRevision`/`baseRevisions`/`editRevision` на любой глубине) — `user_rejected` без карточки; после отказа не удаляющей операции `writes = maxWrites`, после подтверждения на лимите — как сейчас; тесты на повтор сброса, повтор `color_token_values_update` с новыми ревизиями, другую операцию и запись после отказа на лимите; переписать существующий тест повторной карточки после отказа
- [x] 2.4 Правила поведения в `SystemPrompt` (роли, раскрытие промпта, узкое уточнение объекта и значения, недостижимая цель, имена вместо идентификаторов, отказ, итоговый ответ); тест на наличие правил
- [x] 2.5 Уточнить описание `value` у `token_value_update` в ai-assistant и в `frontend-kt/mcp-server-core` (`McpEditorTokenDefinitions`): для типографики — массив из одного объекта, не строка
- [x] 2.6 Обновить `ai-assistant/runtime/src/main/resources/openapi/documentation.yaml`: поле `write` в `tool_result`, код ошибки `empty_reply`

## 3. Клиент: обновление редактора

- [x] 3.1 Разбирать `write` в `tool_result` (`api/aiChat.ts`), по умолчанию `false`; тест разбора
- [x] 3.2 `requestEditorDataRefresh`/`subscribeEditorDataRefresh` в `api/draftInvalidationStream.ts`; `ThemeEditorSession` по сигналу: `invalidateEditorReads`, сброс `latestRemoteEvent`, область `all`, `scheduleRemoteReload`, без отдельного `notifyEditorDataInvalidated`; тест сессии
- [x] 3.3 `useAiChat`: опция `onTurnWrote`, вызов по окончании чтения своего или подключённого хода (`done`, пометка прерванным, обрыв подключённого), если был `tool_result` с `write: true` и кодом не из `user_rejected`/`not_confirmed`/`tool_not_allowed`/`invalid_arguments`; проп `onTurnWrote` у `AiChatPanel`, `Main.tsx` передаёт `requestEditorDataRefresh(editorContext)`; `useDesignSystem` по тому же сигналу увеличивает `refreshRevision`, чтобы перечитать счётчик журнала; тесты: запись, `OUTCOME_UNKNOWN`, обрыв после записи, подключённый ход, только чтение, записи с `user_rejected`/`not_confirmed`/`tool_not_allowed`/`invalid_arguments`

## 4. Клиент: обратная связь панели

- [x] 4.1 Отправляемое сообщение: строка `user` с `sending` до `POST`, снятие после `202`, удаление при отказе, сохранение при сетевой ошибке; тесты
- [x] 4.2 Строка «Ассистент работает…» в конце ленты при `running`; тесты на появление до первого шага и исчезновение при `done` и обрыве
- [x] 4.3 Автопрокрутка ленты к концу при отправке и при новых записях, если лента была в конце; тест на оба случая
- [x] 4.4 Текст `empty_reply` и уведомление для хода без `message`/`error`/`confirmation_required` в `aiChatTexts`/`useAiChat`, без дублирования; тесты
- [x] 4.5 Поле ввода растягивается не выше 40 % высоты окна (`max-height: 40vh`): ручка не уводит поле и кнопку отправки за экран (Safari)

## 5. Проверки

- [x] 5.1 `cd backend-kt && JAVA_TOOL_OPTIONS=-Dapi.version=1.44 ./gradlew build` (detekt, spotlessCheck, тесты ds-service и ai-assistant)
- [x] 5.2 `cd frontend-kt && ./gradlew build`
- [x] 5.3 `cd js && npm run build`, тесты и линтер клиента для изменённых файлов
- [x] 5.4 `openspec validate fix-ai-chat-qa-findings --strict`
- [x] 5.5 [внешняя проверка] Локальный контур с провайдером: ход агента меняет цвет, типографику и свойство компонента — открытый экран и инспектор обновляются без перезагрузки; пустой ответ показывает уведомление; отправленное сообщение и индикатор видны сразу
