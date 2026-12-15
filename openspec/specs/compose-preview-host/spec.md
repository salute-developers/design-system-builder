# compose-preview-host Specification

## Purpose
Загрузка Compose-плагина и управление сеансом превью: жизненный цикл iframe, корреляция сообщений и выбор способа отображения.
## Requirements
### Requirement: Client загружает Compose plugin по runtime URL

`apps/client` SHALL получать базовый URL Compose Preview Plugin из runtime-конфигурации,
загружать `preview-plugin.json` и разрешать iframe entrypoint относительно URL manifest.
Совместимый Compose plugin SHALL объявлять render и component-description bridge operations.

#### Scenario: Совместимый plugin доступен

- **WHEN** manifest объявляет Compose platform, Preview Protocol v1, обязательные
  ready/payload/result/describe/description message types и выбранный component
- **THEN** client MUST создать iframe с entrypoint из manifest.

#### Scenario: Description bridge отсутствует

- **WHEN** manifest не объявляет describe либо description operation
- **THEN** Compose story controls MUST считаться несовместимыми
- **AND** существующее React preview MUST оставаться доступным.

### Requirement: ComposePreviewSession управляет iframe lifecycle

Client SHALL инкапсулировать manifest, iframe window, ready lifecycle, render и describe request
correlation, timeouts и disposal в отдельной `ComposePreviewSession`, не зависящей от `Config`,
`Theme` и component editor models.

#### Scenario: Plugin сообщает о готовности

- **WHEN** session получает совместимый `sdds.preview.ready` от ожидаемых iframe window и origin
- **THEN** session MUST разрешить render и component describe operations.

#### Scenario: Description пришло от другого source или origin

- **WHEN** window получает `sdds.preview.description` от неожиданного source либо origin
- **THEN** session MUST игнорировать сообщение
- **AND** pending describe request MUST сохранить состояние.

#### Scenario: Session уничтожена

- **WHEN** React wrapper unmount-ится или plugin URL меняется
- **THEN** session MUST удалить listeners и timers
- **AND** render и describe pending requests MUST завершиться контролируемой disposal error.

### Requirement: Host коррелирует полный payload и PreviewResult

Ready session SHALL отправлять полный typed `PreviewPayload` в `sdds.preview.payload` envelope
и завершать request только schema-compatible результатом с совпадающим `requestId`.

#### Scenario: Button render успешен

- **WHEN** host отправляет assembled BasicButton payload с новым `requestId`
- **AND** plugin возвращает `PreviewResult.Success` с тем же `requestId`
- **THEN** host MUST отметить актуальный render успешным.

#### Scenario: Предыдущий request вытеснен

- **WHEN** plugin возвращает `PreviewResult.Failure` с `code: "superseded"` для предыдущего
  `requestId`
- **THEN** host MUST завершить соответствующий старый request как failure
- **AND** result MUST NOT изменить UI status актуального request.

#### Scenario: Plugin не отвечает

- **WHEN** ready или render result не получен за настроенный timeout
- **THEN** host MUST завершить ожидание контролируемой timeout error
- **AND** UI MUST оставаться способным пересоздать session или переключиться на React preview.

### Requirement: Component editor переключает React и Compose renderer

`ComponentEditorPreview` SHALL предоставлять явный выбор React или Compose renderer для
пилотной кнопки, сохраняя существующее React preview.

#### Scenario: Выбран React renderer

- **WHEN** пользователь выбирает React
- **THEN** editor MUST использовать текущий `useStory`, CSS variables и React story controls
  без изменения существующего поведения.

#### Scenario: Выбран Compose renderer

- **WHEN** пользователь выбирает Compose для поддержанной пилотной кнопки
- **THEN** preview viewport MUST отображать `ComposePreviewFrame`
- **AND** frame MUST оставаться тем же iframe при последовательных полных payload.

### Requirement: Host проверяется с настоящим production plugin

Client SHALL иметь воспроизводимую browser smoke-проверку с production artifact
`preview-compose-plugin`, доступным по отдельному HTTP origin.

#### Scenario: Cross-origin browser lifecycle работает end-to-end

- **WHEN** React client и Compose plugin запущены на разных локальных HTTP origins
- **THEN** проверка MUST пройти manifest load, iframe ready, payload submission и success result
- **AND** она MUST подтвердить повторный Button render без reload iframe.

### Requirement: Хост показывает warnings успешного результата

Хост превью SHALL выводить в консоль браузера warnings результата `success`, не меняя при этом статус отрисовки.

#### Scenario: Плагин подменил шрифт

- **WHEN** плагин ответил `success` с warning `font_fallback`
- **THEN** хост MUST показать превью как успешное и вывести warning через `console.warn` с кодом и текстом

### Requirement: Статус отрисовки не перекрывает показанный кадр

Плашка «Rendering … preview…» SHALL показываться, только пока кадр текущего получателя ещё не отрисован: при открытии
превью, смене компонента и перезапуске плагина. Новый `payload` для уже показанного кадра MUST NOT показывать плашку:
кадр обновляется на месте. Ошибка отрисовки SHALL показываться как прежде.

#### Scenario: Ввод текста в аргумент story

- **WHEN** превью компонента `Chip` отрисовано, и пользователь посимвольно вводит текст в аргумент `Text`
- **THEN** плашка «Rendering web preview…» MUST NOT появляться
- **AND** превью MUST показать введённый текст после ответа плагина

#### Scenario: Смена компонента

- **WHEN** пользователь открывает другой компонент, и его кадр ещё не отрисован
- **THEN** плашка «Rendering web preview…» MUST показываться до ответа плагина

### Requirement: Compose-плагин живёт в пределах редактора дизайн-системы

Клиент SHALL начинать прогрев при открытии редактора с доступной функцией редактирования компонентов и поддержкой Compose. Когда известен контекст проекта, дизайн-системы и версии, клиент SHALL запрашивать сборку и при её наличии запускать одну сессию независимо от активного раздела и готовности списка компонентов.

#### Scenario: Дизайн-система без Compose-компонентов

- **WHEN** редактор получил данные дизайн-системы и установил, что в ней нет привязанных Compose-компонентов
- **THEN** клиент MUST прекратить прогрев, освободить iframe и остановить обновление адреса сборки

#### Scenario: Первый компонент после редактирования токенов

- **WHEN** пользователь открыл токены и плагин сообщил о готовности до перехода к Compose-компоненту
- **THEN** первый компонент MUST использовать тот же iframe и сессию без повторного запуска Wasm

#### Scenario: Вход в раздел

- **WHEN** пользователь открыл раздел компонентов дизайн-системы с доступным Compose-плагином
- **THEN** редактор MUST начать прогрев до выбора компонента, если сессия ещё не создана

#### Scenario: Переход на Web-компонент и обратно

- **WHEN** пользователь выбрал Web-компонент, а затем снова Compose-компонент
- **THEN** редактор MUST скрыть iframe на время показа Web-компонента и использовать ту же сессию при возврате

#### Scenario: Прямой вход в компонент

- **WHEN** пользователь открыл ссылку на компонент и его данные ещё загружаются
- **THEN** клиент MUST начать выбор сборки сразу после получения контекста и отправить актуальные данные после готовности обеих сторон

#### Scenario: Смена Compose-компонента

- **WHEN** пользователь переходит между темами, разделами, Web- и Compose-компонентами одной дизайн-системы и версии
- **THEN** клиент MUST сохранять сессию и скрывать iframe при отсутствии области Compose
- **AND** для нового Compose-компонента клиент MUST отправить запрос описания и актуальные данные и показать кадр после подтверждения отрисовки его запроса

#### Scenario: Уход из раздела

- **WHEN** пользователь покидает редактор либо меняется проект, дизайн-система, версия или адрес плагина
- **THEN** клиент MUST освободить прежний iframe, таймеры и подписки и игнорировать запоздалые ответы

#### Scenario: Недоступный плагин и восстановление

- **WHEN** сборка отсутствует или браузер не поддерживает Compose
- **THEN** редактор MUST открывать остальные разделы без ожидания плагина
- **WHEN** запущенный плагин сообщает о сбое отрисовки или сессии
- **THEN** хост MUST сохранить существующее восстановление после `render_crashed` и `plugin_crashed`

