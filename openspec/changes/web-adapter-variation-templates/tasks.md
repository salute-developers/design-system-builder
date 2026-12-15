## 1. Модуль web-mapping

- [x] 1.1 Типы `VariationTemplates`, `WebAdapterStyle`, `TemplatesByVariation` и поле `variationTemplates` в `WebAdapterEntry` (`js/cli/src/web-mapping/web-adapter.ts`), экспорт из `src/web-mapping/index.ts`
- [x] 1.2 Функции `selectTemplate(base, byVariation, selection)` и `pairTemplates(style, property, param)`
- [x] 1.3 Тесты функций: выбранное значение с шаблоном, без шаблона, пустой выбор, вариация вне выбора, извлечение пары из конфигурации
- [x] 1.4 Тест данных `web-adapter.json`: у шаблона по значению есть базовый шаблон той же пары; шаблоны пары — не больше чем в одной вариации конфигурации

## 2. Генератор

- [x] 2.1 `toApi` (`src/component-source.ts`) кладёт в web-параметр API шаблоны по значению пары (`variationAdjustments`) из той же конфигурации, что базовый `adjustment`; поле в `WebToken` (`src/generator/componentBuilder/type.ts`)
- [x] 2.2 Вывод конфига (`src/generator/creators/createComponentConfig.ts`) передаёт выбор: стиль вариации — пара, пересечение — члены (флаг → `"true"`), инварианты — пусто; `Prop.createWebToken` выбирает шаблон через `selectTemplate`; `TypographyProp` не меняется
- [x] 2.3 Тест генератора: TextField со стилями `size=xl` (значение `29.008`) и `size=m` даёт для `xl` `1.813rem 0 0.813rem 0`, для `m` и инварианта — базовый шаблон; пересечение `size=xl` + `view` берёт шаблон `size.xl`; без `variationTemplates` вывод не меняется

## 3. Построение шаблонов по значению

- [x] 3.1 Вынести разбор составных значений `import:plasma` (`local/import-plasma-component.ts`) в функцию, которая возвращает базовый шаблон и шаблоны по значению; `import:plasma` выводит запись адаптера с `variationTemplates` вместо предупреждения `approx` при одинаковой форме значения; тест в `local/import-plasma-component.test.ts`
- [x] 3.2 Локальная команда `cli/local` (скрипт в `package.json`) с режимами записи и проверки по клону plasma (`--plasma-dir` обязателен, печатает коммит клона): заполняет `variationTemplates` конфигурации `default` с позициями `$` записанного базового шаблона; пропускает с предупреждением свойства, заданные в сидах (все конфигурации) не только в стилях одной вариации, значения без стиля в сидах, разную форму значения и несовпадение позиций разбора; выводит отличия `clear`; ошибка проверки — только расхождение констант строящихся шаблонов; тест на фикстуре со всеми этими случаями (2026-12-05: инварианты сидов читаются из `appearance.invariants` — раньше проверка искала их внутри `values` и не срабатывала; фикстура теста исправлена, данные `web-adapter.json` не изменились)
- [x] 3.3 Заполнить `web-adapter.json` командой; diff просмотрен, вывод команды (пропуски, в том числе Toast `closeIconMargin`/`contentLeftMargin`, и расхождения `clear`) перечислен в итогах задачи
- [x] 3.4 [внешняя проверка] Режим проверки команды с клоном plasma на коммите, совместимом с ядром `0.393.0-dev.0`, завершается успешно; коммит и предупреждения записаны в итогах задачи (2026-12-05: plasma `57edf2f3ba`, 278 шаблонов по значению в 17 компонентах; предупреждения — Toast `closeIconMargin`/`contentLeftMargin` и 130 отличий `clear` у TextField, TextArea и других полей ввода)
- [x] 3.6 `import:plasma` больше не строит шаблоны по значению: их строит только локальная команда (дубль правила убран при снижении плотности сложности `js/cli`, PR #219); `variation-templates.ts` — общий разбор частей без вложенных условий
- [x] 3.5 Скилл `.claude/skills/add-component/SKILL.md` (шаг про `web-adapter.json`) и `js/CLAUDE.md` описывают `variationTemplates` и команду проверки

## 4. Пакет и проверки js/cli

- [x] 4.1 Поднять версию `@sddsjs/design-system-builder-generator` до 0.3.1 в `package.json` и `package-lock.json` (0.3.0 этой ветки уже опубликована)
- [x] 4.2 `npm run typecheck && npm test` в `js/cli` проходят

## 5. Web-плагин превью (plasma)

- [ ] 5.1 [внешняя проверка] Публикация `@sddsjs/design-system-builder-generator@0.3.1` в npm (пользователь); `npm view @sddsjs/design-system-builder-generator@0.3.1 version` возвращает версию
- [ ] 5.2 Поднять зависимость в plasma `packages/sdds-preview-web-plugin` до 0.3.1, lock обновить из корня plasma
- [x] 5.3 Индекс шаблонов (`src/resolve/templates.ts`) хранит по паре базовый шаблон и шаблоны по значению первой конфигурации с парой; `resolveComponentParams`/`valueForParam` (`src/resolve/properties.ts`) выбирают шаблон через `selectTemplate`: компонент — по `payload.component.variations`, связанные стили — по своей паре в `resolveRelatedComponents` и `resolveComposeVariables` (`src/resolve/related.ts`), инварианты и вложенные стили — пустой выбор
- [x] 5.4 Тесты плагина: TextField `xl` с шаблоном по значению, значение без шаблона, `tab-item` с шаблоном только в `vertical`, стиль связанного компонента в `relatedComponents` и в `compose`-переменных
- [ ] 5.5 `npm run lint`, `npm run build` и тесты плагина проходят; коммит в plasma; `npm run package`; архив в `local-dev/web-preview/preview-web-plugin.zip`, блок `web-provenance` в `local-dev/README.md` (2026-12-05: lint, build и 257 тестов проходят; архив собран `PREVIEW_WEB_PLUGIN_ALLOW_DIRTY=1` с генератором 0.3.1 из `npm pack`, положен в `local-dev`, блок `web-provenance` помечен «do not publish»; ждёт публикации 0.3.1, подъёма зависимости и коммита в plasma)

## 6. Проверки на стенде

- [x] 6.1 [внешняя проверка] Архив опубликован на локальный стенд (`publish-preview-plugin.sh`), `describe` плагина показывает новую сборку (2026-12-05: локальная сборка без коммита plasma, номер `ed81ade87d4e`, `publish-preview-plugin.sh` — «plugin build published»; отчёт `parity-report/variation-templates` показывает `pluginBuild` `ed81ade87d4e`)
- [x] 6.2 [внешняя проверка] `npm run parity -- --components=TextField,Select --design-system=<ДС>` на дизайн-системе, созданной из текущих сидов (локально — `parity`, проект Base, выбрано web-ядро): у переменных с шаблонами по значению нет расхождений в частях вне `$`; разница в подставляемой части перечислена в итогах как задача по сидам (2026-12-05, ДС `parity`, `parity-report/variation-templates`: TextField — 0 расхождений переменных; Select — 12 из 15 переменных без расхождений, остались `textfield-padding`, `left-content-margin`, `right-content-margin` только в точках конфигурации `clear` (вне целей); точки `default` — без расхождений)
- [x] 6.3 `openspec validate web-adapter-variation-templates --strict` проходит
