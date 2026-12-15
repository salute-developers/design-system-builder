## ADDED Requirements

### Requirement: Экспорты шаблонной обёртки задаются манифестом
Манифест компонента SHALL допускать необязательное поле `exports` — имена, которые экспортирует шаблонная обёртка `templates/<X>/<X>.ts` или `<X>.tsx` вместо имени компонента `<X>`. Если поле задано, строка реэкспорта обёртки в `index.ts` компонента MUST содержать перечисленные имена и имена `reexports.local` и MUST NOT содержать `<X>`. Обёртка с `exports` MUST требовать у компонента значения и одну конфигурацию `default`, конфиг темы которой она импортирует; `exports` у дочернего компонента связи `compose` MUST давать ошибку генерации. Без поля строка MUST содержать `<X>` и `reexports.local`, как раньше. Поле `exports` без шаблонной обёртки MUST давать ошибку генерации с именем компонента.

#### Scenario: Обёртка с собственными экспортами
- **WHEN** манифест компонента задаёт `exports: ["LineSkeleton", "TextSkeleton"]`, а в `templates/<X>/` есть обёртка `<X>.ts`
- **THEN** `index.ts` компонента MUST содержать `export { LineSkeleton, TextSkeleton } from './<X>'` и MUST NOT экспортировать `<X>`

#### Scenario: Поле без шаблонной обёртки
- **WHEN** манифест задаёт `exports`, а обёртки `<X>.ts` или `<X>.tsx` в `templates/<X>/` нет
- **THEN** генерация MUST завершиться ошибкой с именем компонента

### Requirement: Skeleton экспортируется как в sdds-serv
Сгенерированный пакет дизайн-системы SHALL экспортировать для компонента `Skeleton` дизайн-системы те же имена, что sdds-serv: `LineSkeleton` (компонент ядра из `lineSkeletonConfig` с конфигом темы дизайн-системы), `TextSkeleton` (`textSkeleton(LineSkeleton)`), `RectSkeleton` и `withSkeleton` из ядра. Имя `Skeleton` MUST NOT экспортироваться. Обёртка MUST браться из шаблона генератора, конфиг темы — генерироваться из данных дизайн-системы в `Skeleton.config.ts`.

#### Scenario: Экспорты пакета
- **WHEN** генерируется пакет дизайн-системы с компонентом `Skeleton`
- **THEN** корневой индекс пакета MUST экспортировать `LineSkeleton`, `TextSkeleton`, `RectSkeleton` и `withSkeleton` и MUST NOT экспортировать `Skeleton`
- **THEN** пакет MUST собираться без ошибок типов

#### Scenario: Значения дизайн-системы
- **WHEN** у `Skeleton` дизайн-системы стиль `view=default` задаёт `gradientColor`
- **THEN** `LineSkeleton` и `TextSkeleton` пакета MUST получать это значение из конфига темы `Skeleton.config.ts`
