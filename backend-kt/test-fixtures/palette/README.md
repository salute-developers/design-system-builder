# Эталон палитры

`palette-golden.json` используется Kotlin-тестом `PaletteGoldenTest` в
`ds-service/feature-themes`. Это отдельная копия эталона клиентских тестов
`js/apps/client/src/modules/palette/fixtures/palette-golden.json`.

Копия внутри backend позволяет собирать и тестировать его без исходников клиента.
При изменении общего алгоритма палитры обновляйте оба эталона и проверяйте обе
реализации. Автоматической синхронизации между копиями нет.
