# AGENTS.md

## О репозитории

`design-system-builder` — общий монорепозиторий DS Builder.

- `backend-kt/` содержит Kotlin backend services и собственный Gradle composite build.
- `frontend-kt/` содержит Kotlin Multiplatform frontend tooling и CLI.
- `js/` содержит React/Vite приложения и Node.js-сервисы предыдущей реализации.
- `openspec/` содержит ADR и spec-driven artifacts для всего продукта.

## Архитектурные границы

- Для Kotlin backend сохранять направление `presentation -> application -> domain`, инфраструктуру размещать в `data`, DI — в `di`.
- Для Kotlin frontend следовать дополнительным правилам из `frontend-kt/AGENTS.md` (модульный граф `core-*`/`feature-*`) и `frontend-kt/cli/AGENTS.md` (правила `:cli` как presentation-слоя).
- Source of truth конфигурационной модели компонентов и дизайн-систем — `backend-kt/ds-service` (схема во Flyway-миграциях, данные `base` в его ресурсах).
- Новая клиентская, CLI и MCP-архитектура развивается в `frontend-kt`.
- Изменения архитектурных контрактов отражать в `openspec`.

## Версии пакетов

Любое изменение `js/cli` поднимает `version` в его `package.json` и `package-lock.json` в той же ветке (`npm version patch --no-git-tag-version`; несовместимое изменение — minor). Одного подъёма на ветку достаточно.

Web-плагин превью живёт в репозитории plasma (`packages/sdds-preview-web-plugin`); в DS Builder попадает только его архив `local-dev/web-preview/preview-web-plugin.zip`. Порядок правок генератора и плагина и доставки архива — в `.agents/skills/web-preview-plugin-flow/SKILL.md`.

## Проверки

При добавлении, удалении или переименовании Gradle-модуля, изменении зависимостей
или общих настроек сборки обновлять снимок выборочного CI из корня репозитория:

```bash
tools/verification/refresh-graph
```

Коммитить `.verification/module-graph.json` вместе с изменением сборки; граф вручную
не редактировать. Обновление этого защищённого пути включать в scope OpenSpec Change.
Порядок регистрации модулей, проверки потребителей и поведение устаревшего снимка —
в [инструкции выборочных проверок](tools/verification/README.md).

Проверять изменённую часть из её директории:

```bash
cd js && npm run build
cd backend-kt && ./gradlew build
cd frontend-kt && ./gradlew build
```

Не переносить в Git локальные `.env`, `.gradle`, `.kotlin`, `build`, `node_modules` и `.sdds`.

## Pull requests

Описание PR составлять по шаблону из `.agents/skills/pr-description/SKILL.md`.
