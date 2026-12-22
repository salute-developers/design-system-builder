## 1. Разбор config

- [x] 1.1 В `js/cli/src/generator/themeBuilder/types/constants.ts` заменить `ScreenName`/`SCREEN_NAMES` на шаблон имени экрана `BREAKPOINT_NAME_PATTERN` и функцию тега на основе `camelToKebab` из `themeBuilder/utils/other.ts`; `Breakpoint.name` — `string`; `webBreakpoints` не менять
- [x] 1.2 В `parseBreakpoints` (`js/cli/src/local-theme-source.ts`) проверять имя по шаблону и на повтор, порядок — по возрастанию `from` и `to` соседних экранов; правила начала и конца сетки оставить
- [x] 1.3 `LocalThemeSet.breakpoints` и `ThemeSetSource.breakpoints` сделать необязательными: `undefined` — ключа в config нет
- [x] 1.4 Обновить JSDoc `parseBreakpoints` и справку `generate:theme`/`generate:ds` в `theme.ts` и `ds.ts`

## 2. Генерация типографики

- [x] 2.1 `TokensContent.typographyTokens` — `{ root: string; screens: Record<string, string> }`
- [x] 2.2 `createTypographyTokens` принимает список экранов (по умолчанию `webBreakpoints`): набор на каждый экран по `tags[0]`, ключ есть для каждого экрана (пустая строка без стилей и для темы без типографики), основа `:root` и JS-ссылки — от первого экрана
- [x] 2.3 Протянуть список экранов из `generateThemeSet` в `createThemeVariables`; `getTypographyBreakpoints` (чтение через `Object.hasOwn`), `generateTokens`, `generateDefaultTokens` перевести на новую форму
- [x] 2.4 В `generateThemes` (`generate-theme.ts`) при заданных `breakpoints` до `rm` проверить темы с включёнными стилями типографики: у каждого экрана есть стили, стили каждого экрана есть у первого; ошибки с именами экрана, тега или стиля и темы

## 3. Тесты

- [x] 3.1 `theme.test.ts`: переписать кейсы `неизвестный экран` (`screenXL` теперь валиден — заменить на неверные имена `Mobile`, `screen-s`, `screen_s`, `2xl`, `desktop2x`, `экран`), `нарушен порядок экранов` (пример из трёх экранов с убывающими границами) и `повтор экрана` (новое сообщение)
- [x] 3.2 `theme.test.ts`: свои имена и четыре экрана, два экрана без сравнения границ, экран без стилей и стиль не у первого экрана с неизменным каталогом результата, без `breakpoints` при неполных данных — успех, тема без типографики
- [x] 3.3 `typography-tokens.test.ts`: перейти на `screens.screenS`, добавить свой экран и экран с именем `constructor`
- [x] 3.4 Убедиться, что без `breakpoints` содержимое `src/theme` и `tokens/index.ts` не изменилось (существующие тесты)

## 4. Версия и проверки

- [x] 4.1 `npm version patch --no-git-tag-version` в `js/cli`
- [x] 4.2 `cd js/cli && npm run typecheck && npm test`
- [x] 4.3 `cd js && npm run build`
- [x] 4.4 `openspec validate allow-custom-web-breakpoints --strict`

## 5. Замечания ревью PR #260

- [x] 5.1 В `assertBreakpointStyles` проверять совпадение наборов стилей каждого экрана с первым в обе стороны
- [x] 5.2 В `assertBreakpointStyles` проверять, что у каждого включённого стиля описанного экрана есть значение в `web_typography.json`; ошибка с полным ключом токена и темой
- [x] 5.3 Оставить `"breakpoints": null` равным отсутствию ключа, покрыть тестом в `theme.test.ts` (`writeBreakpoints(null)`); frontend-kt не меняется
- [x] 5.4 Тесты в `missingStyles` (`theme.test.ts`): стиль только у первого экрана, стиль без web-значения — ошибка и неизменный каталог результата; без `breakpoints` стиль без web-значения генерацию не ломает
- [x] 5.6 Обновить JSDoc `assertBreakpointStyles` и `generateThemes`
- [x] 5.5 `cd js/cli && npm run typecheck && npm test`, `openspec validate allow-custom-web-breakpoints --strict`
