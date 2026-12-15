## Why

Создание дизайн-системы замедляется с каждой новой дизайн-системой в базе: на локальном стенде после прогонов e2e оно занимает 25–150 с и не укладывается в 30-секундный бюджет UI. Причина: в таблицах модели компонентов нет индексов по ссылке на родителя. Часть из них пропала в `V7`, части не было никогда. Каждая выборка дочерних строк читает таблицу целиком, а эти таблицы растут с каждой дизайн-системой, в том числе удалённой: удаление мягкое и строки не убирает. Та же зависимость ждёт дев и прод по мере роста числа дизайн-систем.

Замер на одной базе (7 дизайн-систем): одно создание делает 2313 полных проходов по `appearance_combination_members` (35 млн прочитанных строк), 1647 по `component_style_reference_styles` (17 млн) и 126 по `variation_property_values` (15 млн). Время растёт линейно: 8,9 с при 2 дизайн-системах и 12,0 с при 7. С индексами ниже — 7,4 с, и полные проходы по растущим таблицам исчезают.

## What Changes

- Миграция Flyway `V53` в `ds-service` добавляет индексы по ссылкам на родителя в таблицах модели компонентов:
  - `appearance_combination_members(appearance_combination_id)`;
  - `component_style_reference_styles(reference_id)`;
  - `variation_property_values(style_id)` и `variation_property_values(appearance_id)`;
  - `appearance_variation_values(appearance_variation_id)`;
  - `component_style_reference_revisions`: `invariant_property_value_id`, `variation_property_value_id`, `style_combination_id`, `target_appearance_id`;
  - `appearance_combinations(appearance_id)`, `style_combinations(appearance_id)`, `invariant_property_values(appearance_id)`;
  - `style_combination_members(combination_id)`;
  - `property_variations(variation_id)`.
- Интеграционный тест проверяет, что после миграций все эти индексы есть в схеме. Отсутствие полных проходов при создании проверяется замером на локальном стенде.
- Запросы, API, данные и поведение не меняются.

## Capabilities

### New Capabilities

Нет.

### Modified Capabilities

- `design-system-creation`: добавляется требование, что создание дизайн-системы выбирает дочерние строки модели компонентов по индексу и не читает растущие таблицы полным проходом.

## Impact

- `backend-kt/ds-service/runtime`: новая миграция `V53__component_child_lookup_indexes.sql` и интеграционный тест в `src/test`.
- Персистентность: 14 новых индексов в `ds_registry`. Код Kotlin, API шлюза и `ds-service` не меняются.
- Развёртывание: на дев и прод `CREATE INDEX` ненадолго блокирует запись в эти таблицы на время применения миграции. При текущих объёмах (до сотен тысяч строк) это секунды.
- Номер `V52` уже занят в релизе и в PR #243, поэтому берётся `V53`. Перед влиянием номер сверяется с dev.
- Побочный эффект: те же выборки в редакторе компонентов, журнале и при импорте тоже перестают читать таблицы целиком.
- `frontend-kt` и `js` не затрагиваются.
