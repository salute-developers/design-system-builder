## 1. Общие тестовые векторы

- [x] 1.1 Создать `frontend-kt/feature-theme/src/jvmTest/resources/native-gradient-normalization-vectors.json`: Linear за 100 % (`surfaceNegativeGradient` → `#FBB2BAFF`), Linear меньше 0, все стопы больше 1 и все меньше 0, резкий переход, Angular, Radial iOS с `startRadius` 0 и не 0, Radial Android с `R · m ≤ 1` и `> 1`, Radial с отрицательным стопом, полупрозрачные цвета, нераскрытая ссылка, слой `color`, значение в пределах
- [x] 1.2 Зарегистрировать файл векторов как вход проверки клиента в `tools/verification` по `tools/verification/README.md`; при изменении снимка — `tools/verification/refresh-graph`

## 2. ds-service: проверка и хранение как есть

- [x] 2.1 `WebGradientGrammar`: позиция стопа — знаковое число от −1000 до 1000; центр Radial и Conic по-прежнему 0–100; обновить KDoc `WebGradientGrammar` и `GradientStop`
- [x] 2.2 `ColorValueShape.stopsViolation`: `locations` от −10 до 10, не убывают; текст ошибки; KDoc `nativeLayerViolation`
- [x] 2.3 Тесты `WebGradientGrammarTest` и `ColorValueShapeTest`: 269.94 % и −20 % принимаются, 1000.1 % и убывающие позиции отвергаются, центр 150 % по-прежнему отвергается; `ColorValueShape.kind` даёт `GRADIENT`
- [x] 2.4 `ColorJournalValuePresenterTest`: журнал показывает позицию `269.94 %` у web и у платформы
- [x] 2.5 HTTP-тесты на Postgres: запись `surfaceNegativeGradient` операцией цветового токена и `PUT token-values` возвращает значения без изменений; импорт архива темы с такими значениями (`ThemeImportHttpPostgresIntegrationTest`)
- [x] 2.6 `documentation.yaml`: тексты правил позиций web и `locations`
- [x] 2.7 `ai-assistant` `ThemeTools`: в описании формата указать, что позиции могут выходить за 0–100 % и хранятся как есть

## 3. frontend-kt: нормализатор и потребители

- [x] 3.1 `feature-theme` domain: `NativeGradientNormalizer.normalize` и `clipStops` по правилу из design (обрезка с интерполяцией в предварительно умноженном sRGB для `linear`/`angular`, растяжение радиуса для `radial`: iOS `s + m · (e − s)`, Android `min(1, R · m)` с обрезкой остатка), KDoc на русском
- [x] 3.2 Тест нормализатора в `jvmTest` по векторам из 1.1
- [x] 3.3 `TokenValueNormalizer`: для `gradient` платформ `ios` и `android` вызывать нормализатор, `web` не трогать; тест `theme fetch` на запись `ios_gradient.json`, `android_gradient.json` и `web_gradient.json`
- [x] 3.4 `plugins/android-studio`: `PreviewTokenResolver` нормализует вместо отказа «Позиция стопа вне диапазона», `gradientBrush` в `TokenValuePreviews` строит кисть из нормализованного слоя; тесты
- [x] 3.5 `plugins/figma-core` `CssPaint` (через `clipStops`) и `ColorExport` (через `normalize`): нормализовать вместо `coerceIn(0.0, 1.0)`, сравнение режимов по нормализованным стопам; тест в `FigmaExportPlannerEdgeTest`
- [x] 3.6 `ThemeWritePlanBuilder`: пометка о нормализации в `description` токена и режима в `meta.json`, только если нормализатор изменил значение `ios`/`android`; тест `theme fetch` (пометка есть у нормализованного, нет у остальных, пустое и непустое описание)

## 4. js/apps/client: редактор, производные значения, превью

- [x] 4.1 `gradient.ts`: `parseWebLayer` принимает знаковые позиции −1000…1000, `formatWebLayer` не зажимает позицию; обновить `gradient.test.ts` (случай 120 % теперь допустим)
- [x] 4.2 `nativeGradientNormalization.ts`: `normalizeNativeLayer` и `clipStops` по правилу design с интерполяцией в предварительно умноженном sRGB; тест по векторам из 1.1, прочитанным по относительному пути
- [x] 4.3 `nativeGradient.ts`: `formatNativeLayer` пишет `locations` без обрезки, `nativeStops` принимает −10…10, `rotatedConicStops` сначала обрезает стопы через `clipStops`, цвет шва — той же интерполяцией; тесты
- [x] 4.4 `composePreview/assembler.ts` `normalizeGradient`: нормализовать слой `android` до проверки позиций; `composePreview/webTokenValues.ts`: линейные слои web через `clipStops` вместо зажатия; тесты сборщика Compose (стоп 2.6994) и web (стоп 269.94 % → `#FBB2BAFF` в 1)
- [x] 4.5 `ColorPickerPopover`: поле позиции без зажатия (−1000…1000, вне диапазона — возврат прежнего значения), маркер стопа за краем у правого/левого края полосы, фон полосы с записанными позициями, перетаскивание по-прежнему 0–100
- [x] 4.6 Тест экрана `ColorTokensScreen`: позиция 269.94 записывается в web как есть, маркер у правого края, ввод 1000.1 откатывается, подсказка диапазона; e2e на стенде — после выкладки

## 5. js/cli: web как есть

- [x] 5.1 Тест `theme.test.ts`: градиент со стопом 269.94 % попадает в CSS-переменную без изменений (код генератора не меняется; если всё же меняется — поднять версию `js/cli`)

## 6. Локальные проверки

- [x] 6.1 `cd backend-kt && JAVA_TOOL_OPTIONS=-Dapi.version=1.44 ./gradlew :ds-service:feature-themes:check` и интеграционные тесты `ds-service` из 2.5
- [x] 6.2 `cd frontend-kt && ./gradlew :feature-theme:check :plugins:android-studio:check :plugins:figma-core:check`
- [x] 6.3 `cd js/apps/client && npm run lint && npm test && npm run build`; `cd js/cli && npm test`
- [x] 6.4 `tools/verify` для изменённых частей

## 7. Проверка вида на платформах

- [x] 7.1 Web: страница со свотчем `surfaceNegativeGradient` из исходной строки и с текущим состоянием редактора — скриншот
- [x] 7.2 iOS: установить runtime симулятора, собрать SwiftUI-приложение на `SDDSThemeCore` с `LinearGradient` из нормализованного слоя и, для сравнения, из исходного — скриншоты
- [x] 7.3 Android: создать AVD телефона, собрать Compose-экран на `Gradients.Linear` plasma-android с нормализованным и исходным слоем — скриншоты
- [x] 7.4 [внешняя проверка] Пользователь сравнил скриншоты web, iOS и Android и подтвердил корректность нормализации
- [ ] 7.5 [внешняя проверка] Генерация `dsbuilder-ios` и Gradle-плагина plasma-android на `.sdds` с `surfaceNegativeGradient` проходит без ошибки диапазона

## 8. Эллиптический Radial (PLASMABLDR-318)

- [x] 8.1 `WebGradientGrammar` и `WebGradientLayer.Radial`: два радиуса `radiusX`/`radiusY` без требования равенства; `ColorJournalValuePresenter` и клиентский `journalTokenValues.ts` показывают оба; тесты грамматики, журнала, HTTP-записи и импорта архива со значением `dark.text.default.accent-gradient` из `sdds_bizcom`
- [x] 8.2 `documentation.yaml` и `ai-assistant` `ThemeTools`: формат `radial-gradient(<rx>% <ry>% at …)` и правило нативного круга `max(RX, RY)/100`
- [x] 8.3 Клиент `gradient.ts`: модель хранит второй радиус, разбор и запись эллипса, второй радиус заполняется везде, где модель строится не из web (`GRADIENT_DEFAULTS`, нативный слой, смена типа), поле «Радиус» меняет оба радиуса в пропорции, обводка на плоскости — эллипс; `validation.ts` — текст формата; тесты
- [x] 8.4 Клиент `nativeGradient.ts`: Radial iOS и Android из эллипса — круг радиуса `max(RX, RY)`; тесты
- [x] 8.5 Нормализатор Kotlin и TS: Android Radial с радиусом больше 1 → радиус 1, `locations · R`, обрезка (условие срабатывания — стоп вне 0..1 или радиус Android больше 1; делитель `min(max(m, 1), 1 / R)`); слой без радиуса не меняется; новые общие векторы
- [x] 8.6 Скриншоты web, iOS и Android для `dark.text.default.accent-gradient`: web как есть, iOS и Android — построенные из web значения после нормализации (импортированные значения bizcom вырождены: радиус 0)
- [x] 8.7 Проверки из раздела 6 и `tools/verify fast`
- [x] 8.8 Импорт архива темы: web-цвета `rgb()`/`rgba()` (сплошной слой и цвет стопа) переводятся в HEX в `ThemeArchiveParser`; тесты парсера (градиент и цвет) и импорта архива со слоем `rgb(0, 125, 128)`

## 9. Замечания ревью PR #256

- [x] 9.1 Нормализатор Kotlin и TS: у сужающегося Radial iOS делитель не больше `s / (s − e)`, `endRadius` не меньше 0, остаток стопов обрезается; общие векторы
- [x] 9.2 Нормализатор Kotlin и TS: углы Angular iOS вне −360…360 сдвигаются на целые обороты, в том числе у слоя со стопами в 0..1; общие векторы
- [x] 9.3 Клиент `formatNativeLayer`: Conic iOS при `A > 0` пишет `A − 360…A`; `parseNativeLayer` приводит начальный угол к 0–360°; тесты
- [x] 9.4 Клиент `rotatedConicStops`: перед сдвигом дополнять стопами в 0 и 100 цвета крайних; тесты на `20%…120%` и `−20%…80%`
- [x] 9.5 Порядок выпуска: CLI с нормализацией раньше бэкенда на проде — в design.md и описании PR
- [x] 9.6 Проверки из раздела 6 и `tools/verify fast`; ответы в тредах ревью

## 10. Второй раунд ревью PR #256

- [x] 10.1 Нормализатор Kotlin и TS: угол Linear вне −360…360 сдвигается на целые обороты на iOS и Android, в том числе у слоя со стопами в 0..1; общие векторы `450`, `−450`, `360`
- [x] 10.2 `theme fetch`: слой, углы которого не сдвигаются в −360…360, — ошибка с именем токена, платформой и углами; тест `TokenValueNormalizer`
- [x] 10.3 Клиент: Conic iOS пишет `A − 90` в (−360, 0], `parseNativeLayer` читает `startAngle + 90`; Android сдвигает стопы на `(A − 90) / 360`; тесты на 0°, 90°, 180°, 270°; превью своего значения Android — с 90°
- [x] 10.4 Проверки из раздела 6 и `tools/verify fast`; ответы в тредах ревью
