## ADDED Requirements

### Requirement: Сиды не задают лишних значений перекрытых свойств
Сиды web-компонента MUST NOT задавать значение свойства в вариации, если в sdds-serv его перекрывает другая вариация того же компонента или связанный компонент. У SegmentGroup `groupFilledBackgroundColor` SHALL задаваться только в `filledBackground`: в sdds-serv `filledBackground` перекрывает `view`, а генератор DS Builder применяет `view` последней. У Steps `dividerColor`, `completedIndicatorColor`, `completedIndicatorColorHover`, `completedIndicatorBackground`, `completedIndicatorBackgroundHover`, `completedTitleColor` и `completedTitleColorHover` SHALL задаваться только в StepItem: StepItem задаёт их на элементе каждого шага. Свойства остаются в модели компонента; удаляются значения и привязка свойства к лишней вариации. Тест ресурса сидов SHALL закреплять отсутствие этих значений и привязок, чтобы повторный `seeds:update` их не вернул.

#### Scenario: Новая дизайн-система, SegmentGroup
- **WHEN** дизайн-система создаётся из сидов
- **THEN** у SegmentGroup `groupFilledBackgroundColor` MUST быть привязан только к `filledBackground` и задан только в стиле `filledBackground=true`, и заливка MUST отображаться цветом `surface.default.transparent-secondary`

#### Scenario: Новая дизайн-система, Steps
- **WHEN** дизайн-система создаётся из сидов
- **THEN** у Steps MUST NOT быть значений и привязок `dividerColor` к `view` и шести свойств `completed*` к `itemView`, а у StepItem каждый стиль `view` MUST задавать все семь свойств без состояний

#### Scenario: Повторное обновление сидов
- **WHEN** `seeds:update` записывает SegmentGroup или Steps из пакета sdds-serv
- **THEN** тест ресурса сидов MUST падать, пока лишние значения не убраны

### Requirement: Перенос удаления в существующие дизайн-системы
SQL-миграция Flyway SHALL удалять те же значения из активного черновика каждой не удалённой дизайн-системы и компонента, не удалённого из неё. Значение SHALL удаляться вместе с платформенными поправками, только если действующая строка без состояний совпадает с прежним сидом (тот же токен, без `alpha` и цветовой поправки) у того же свойства и стиля нет значений состояний и у строки нет действующей платформенной поправки (`value` или `template`): в прежнем сиде поправок у этих строк не было, значит поправку задал пользователь. Для SegmentGroup у свойства в той же конфигурации SHALL быть значения в `filledBackground`. Привязка свойства к вариации SHALL удаляться, если значений и пересечений свойства в этой вариации не осталось ни в одной конфигурации. Журнал SHALL получать автора `system`. Значения опубликованных версий и `baseline` MUST NOT изменяться; привязки не версионируются, их удаление действует сразу везде.

#### Scenario: Нетронутое значение и привязка Steps
- **WHEN** у Steps в единственной конфигурации `view=default` `dividerColor` = `surface.default.solid-default` и `view=accent` `dividerColor` = `surface.default.accent`, как в прежнем сиде
- **THEN** оба значения MUST быть удалены из черновика с автором `system`, и привязка `dividerColor` к `view` MUST быть удалена

#### Scenario: Пользователь изменил значение
- **WHEN** у SegmentGroup `view=filled` `groupFilledBackgroundColor` = токен `surface.default.accent`
- **THEN** значение и привязка `groupFilledBackgroundColor` к `view` MUST остаться

#### Scenario: Пользователь задал платформенную поправку
- **WHEN** у Steps `view=default` `dividerColor` = `surface.default.solid-default`, как в прежнем сиде, и у этой строки есть действующая платформенная поправка `value` или `template`
- **THEN** значение, его поправка и привязка `dividerColor` к `view` MUST остаться

#### Scenario: Значение с состоянием
- **WHEN** у Steps `itemView=default` есть значение `completedTitleColor` для состояния
- **THEN** значения `completedTitleColor` этого стиля MUST остаться

#### Scenario: Нет значений в filledBackground
- **WHEN** у SegmentGroup в конфигурации нет значений `groupFilledBackgroundColor` в `filledBackground`
- **THEN** значения `groupFilledBackgroundColor` в `view` этой конфигурации MUST остаться

#### Scenario: Опубликованная версия
- **WHEN** у дизайн-системы есть опубликованная версия с `dividerColor` у Steps
- **THEN** опубликованная версия MUST по-прежнему отдавать это значение

#### Scenario: Повторное выполнение
- **WHEN** SQL миграции выполняется повторно на тех же данных
- **THEN** он MUST NOT писать в черновики
