## ADDED Requirements

### Requirement: Инструменты локальной разработки вне пакета

Инструменты, которые нужны только при разработке в репозитории DS Builder — импорт компонента из plasma
(`npm run import:plasma`), обновление сидов ds-service (`npm run seeds:update`), запись и чтение пакета компонентов
`.sdds/components` для них и дополнения сидов `seed-overrides.json`, — SHALL лежать в `js/cli/local` и MUST NOT
попадать в npm-пакет генератора. Код генератора в `js/cli/src` MUST NOT импортировать модули из `js/cli/local`;
тестам генератора это разрешено (запись пакета `.sdds/components` для фикстур). `typecheck` и
`npm test` пакета SHALL проверять и `local`.

#### Scenario: Состав пакета

- **WHEN** выполняется `npm pack` в `js/cli`
- **THEN** архив MUST NOT содержать `import-plasma-component.ts`, `component-package.ts`, `component-seeds.ts` и `seed-overrides.json`
- **THEN** архив MUST содержать всё, что нужно командам `theme`, `components`, `ds`, `api-meta`, `manifests` и точке входа `./web-mapping`

#### Scenario: Локальные команды

- **WHEN** разработчик выполняет `npm run import:plasma` или `npm run seeds:update` с прежними аргументами
- **THEN** команды MUST работать как до переноса
