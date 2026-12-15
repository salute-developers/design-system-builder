## 1. Перенос

- [x] 1.1 Перенести в `js/cli/local` файлы `import-plasma-component.ts`, `component-package.ts`, `component-seeds.ts`, `data/seed-overrides.json` и тесты `import-plasma-component.test.ts`, `component-package.test.ts`, `component-seeds.test.ts`; поправить импорты (`local` → `src`), пути по умолчанию (`DEFAULT_SEED_OVERRIDES`, корень CLI)
- [x] 1.2 Проверить, что код `src` (не тесты) ничего не импортирует из `local`; тесты `runtime-props.test.ts` (`writeComponentEntries`) и `core-props.test.ts` (`DEFAULT_SEEDS`) импортируют из `local`; `componentKebab` нужна опубликованному `src/react-docs` (#201), поэтому она в `src/component-name.ts`, а `local/component-package.ts` её реэкспортирует
- [x] 1.3 `package.json`: пути `import:plasma` и `seeds:update`, маска `npm test` с `local`; `tsconfig` включает `local`; версия `js/cli` уже поднята в этой ветке (`0.3.0`), одного подъёма на ветку достаточно

## 2. Документация

- [x] 2.1 Пути в `js/CLAUDE.md`, `js/README.md`, `js/cli/README.md`, скилле `add-component`

## 3. Проверки

- [x] 3.1 `npm run typecheck`, `npm test` в `js/cli`; `cd js && npm run build`
- [x] 3.2 `npm pack --dry-run`: в архиве нет файлов из `local`, есть всё для команд генератора; `npm run seeds:update -- --overrides-only --dry-run` и `npm run import:plasma -- --help` работают
- [x] 3.3 `openspec validate --strict`
