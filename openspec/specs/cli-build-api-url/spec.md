# cli-build-api-url Specification

## Purpose

Определяет настройку встроенного адреса backend для клиентских дистрибутивов при сборке, приоритет окружения запуска и выбор адресов DEV/PROM в CI.

## Requirements

### Requirement: Настройка адреса backend при сборке

Общий клиентский модуль SHALL встраивать непустое значение `DSBUILDER_API_URL` из окружения сборки как `DEFAULT_API_URL` для всех Kotlin-целей. При отсутствии или пустом значении SHALL использоваться `https://gateway.design-system-builder.ru`. Некорректный непустой URL MUST останавливать сборку; поддерживается абсолютный HTTP(S) URL с непустым адресом сервера без учётных данных, строки запроса и фрагмента.

#### Scenario: Сборка для выбранного backend
- **WHEN** CLI собирается с `DSBUILDER_API_URL=https://gateway-dev.design-system-builder.ru`
- **THEN** встроенный адрес по умолчанию MUST равняться этому значению на JVM, Node.js и native

#### Scenario: Сборка без настройки
- **WHEN** переменная сборки отсутствует или пуста
- **THEN** встроенный адрес MUST равняться `https://gateway.design-system-builder.ru`

#### Scenario: Повторная сборка с новым адресом
- **WHEN** после сборки меняется или удаляется переменная сборки и запускается повторная сборка с тем же каталогом результатов
- **THEN** встроенный адрес MUST соответствовать новой конфигурации, включая возврат к запасному адресу

#### Scenario: Некорректный адрес
- **WHEN** непустое значение сборки не является допустимым HTTP(S) URL
- **THEN** сборка MUST завершиться ошибкой с указанием `DSBUILDER_API_URL`

### Requirement: Окружение запуска имеет приоритет

Общий resolver SHALL сохранять существующий приоритет переданного значения, окружения процесса и доступного проектного окружения над встроенным адресом. Встроенный адрес SHALL сохранять источник `CODE_DEFAULT` и действующие ограничения `resolveForWrite`.

#### Scenario: Переопределение установленного CLI
- **WHEN** CLI собран с одним адресом, а при запуске задан другой `DSBUILDER_API_URL`
- **THEN** resolver MUST выбрать адрес окружения запуска

#### Scenario: Источник встроенного адреса
- **WHEN** resolver выбирает встроенный адрес
- **THEN** источник MUST равняться `CODE_DEFAULT`
- **AND** `resolveForWrite` MUST сохранять отказ для такого источника

### Requirement: CI использует адреса веб-клиента

Релизный workflow CLI SHALL передавать `vars.VITE_API_GATEWAY_URL_PROM` как `DSBUILDER_API_URL` сборки. Проверочный workflow Kotlin frontend SHALL использовать PROM для `master` и DEV для остальных веток; для PR SHALL учитываться целевая ветка. Адрес DEV SHALL браться из `vars.VITE_API_GATEWAY_URL_DEV`. Отсутствие выбранной переменной CI MUST давать явную ошибку до сборки дистрибутива.

#### Scenario: Релиз PROM
- **WHEN** запускается сборка релизного дистрибутива CLI
- **THEN** встроенный адрес MUST соответствовать `vars.VITE_API_GATEWAY_URL_PROM`

#### Scenario: Проверочная сборка DEV
- **WHEN** проверочный workflow запускается для `dev` или PR в `dev`
- **THEN** сборка MUST использовать `vars.VITE_API_GATEWAY_URL_DEV`

#### Scenario: Проверочная сборка PROM
- **WHEN** проверочный workflow запускается для `master` или PR в `master`
- **THEN** сборка MUST использовать `vars.VITE_API_GATEWAY_URL_PROM`

#### Scenario: Не настроен адрес CI
- **WHEN** выбранная переменная адреса CI отсутствует или пуста
- **THEN** workflow MUST завершиться с явной ошибкой до сборки дистрибутива
