## 1. Удаление генератора

- [x] 1.1 Удалить `generateThemeData` и импорты, нужные только ему (`buildDefaultTheme`, `createMetaTokens`, `createVariationTokens`), из `js/apps/client/src/controllers/designSystem/index.ts`
- [x] 1.2 Удалить `buildDefaultTheme` из `controllers/themeBuilder/themes/builders.ts` и функции `createDefault*Tokens` из `controllers/themeBuilder/tokens/*/creators.ts`
- [x] 1.3 Удалить каталоги `controllers/themeBuilder/tokens/*/default`, файл `controllers/themeBuilder/tokens/color/utils.ts`, типы `ThemeConfig` и `Grayscale` из `controllers/themeBuilder/types/theme.ts`
- [x] 1.4 Удалить `shiftAccentColor`, `updateColorSaturation` и `getPaletteColorByValue` из `utils/color.ts` вместе со ставшими лишними импортами `generalColors`, `PlasmaSaturation`, `GeneralColor` и `ComplexValue` (проверить по файлу: `noUnusedLocals` выключен); удалить `baseColors` из `types/constants.ts` и тип `ComplexValue` из `types/other.ts`
- [x] 1.5 Удалить `controllers/themeBuilder/examples/buildDefaultThemeWithUserConfig.ts`; в `controllers/themeBuilder/README.md` убрать описание `buildDefaultTheme`, этого примера и каталогов `default` всех типов токенов и вместо них сослаться на создание темы в ds-service

## 2. Проверки

- [x] 2.1 Поиск по `js/apps/client/src` не находит `generateThemeData`, `buildDefaultTheme`, `createDefault`, `ThemeConfig`, `Grayscale`, `shiftAccentColor`, `updateColorSaturation`, `getPaletteColorByValue`, `baseColors`, `ComplexValue`, `getTokensNames` и каталогов `tokens/*/default`
- [x] 2.2 `cd js && npm run build` и `npm test` в `js/apps/client` проходят
- [x] 2.3 Пересчитать базовую линию Strictacode javascript-client (`tools/strictacode baseline-set javascript-client:apps/client` из `js`; защищённый путь `strictacode-policy`, разрешено разработчиком): сравниваемые метрики выросли из-за удаления простых таблиц; новая линия также фиксирует абсолютные счётчики, выросшие на `origin/dev` после прошлого пересчёта
- [x] 2.4 `tools/verify fast --change remove-client-default-theme-generator` проходит
