## Зачем

В `js/cli/src` рядом с кодом генератора лежат инструменты, которые нужны только при разработке DS Builder в этом
репозитории: импорт компонента из plasma (`import:plasma`) и обновление сидов ds-service (`seeds:update`). Ни одна
команда опубликованного `dsbuilder-web-generator` их не использует, но они попадают в npm-пакет генератора вместе со
всем `src` — включая данные сидов (`seed-overrides.json`), которые пакету не нужны. Это путает, что из `js/cli`
публичный генератор, а что — локальная кухня репозитория.

## Что меняется

- Инструменты локальной разработки переезжают из `js/cli/src` в `js/cli/local`: `import-plasma-component.ts`,
  `component-package.ts`, `component-seeds.ts`, `data/seed-overrides.json` и их тесты.
- Каталог `local` не публикуется: в `files` пакета только `bin` и `src`, отдельное исключение не нужно.
- Направление зависимостей: `local` использует `src` (`web-mapping`, `component-source`, `package-output` и т. п.),
  код `src`, кроме тестов, не импортирует ничего из `local`.
- Команды `npm run import:plasma` и `npm run seeds:update` остаются с теми же аргументами; `typecheck` и `npm test`
  покрывают `local`.
- Поведение генератора и инструментов не меняется; меняется только состав npm-пакета (patch-версия `js/cli`).

## Возможности

### Новые возможности

Нет.

### Изменяемые возможности

- `web-generator-package`: пакет не содержит инструментов локальной разработки репозитория.

## Влияние

- **js/cli**: перенос файлов в `local/`, пути `npm run import:plasma` и `seeds:update`, `tsconfig`, маска тестов,
  patch-версия в `package.json` и `package-lock.json`.
- **Документация**: `js/CLAUDE.md`, `js/README.md`, `js/cli/README.md`, скилл `add-component`.
- backend-kt, frontend-kt, клиент и плагин превью не затронуты.
