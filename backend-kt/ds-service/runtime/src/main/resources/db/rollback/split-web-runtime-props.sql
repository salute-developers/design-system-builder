-- Аварийный откат изменения split-web-runtime-props перед возвратом образа ds-service на версию без типа `enum`.
-- Предпочтительный откат — исправление вперёд или промежуточный образ, который знает `enum`.
--
-- Прежняя версия не читает тип `enum` (`PropertyTypeDb.fromWire` вернёт `null` для колонки NOT NULL) ни в общем
-- каталоге, ни в снимках релизов Core. Удалить такие строки из снимков нельзя: на них ссылаются платформенные имена
-- релиза и выбор Core дизайн-систем. Поэтому скрипт переводит тип `enum` в `value` в `properties` и
-- `core_release_properties` и очищает `enum_values`. Сохранённые значения остаются строками и для прежней версии
-- выглядят как значения типа `value`. Схема (`V34`, `V35`) остаётся: значение перечисления PostgreSQL не удаляется,
-- пустая колонка `enum_values` прежней версии не мешает, а Flyway прежней версии пропускает миграции из будущего.
-- Ограничения CHECK `enum_values` из `V35` тоже остаются: пара `type = 'value'`, `enum_values = NULL` им
-- удовлетворяет, а снятые ограничения после повторной выкатки не вернулись бы — `V35` уже в истории Flyway.
--
-- Последствия:
-- - `core_releases.normalized_meta` неизменяема и по-прежнему содержит `"type": "enum"` и `values`; прежний образ
--   отвергает `enum` при разборе меты, поэтому публикация превью для такого релиза после отката невозможна;
-- - после повторной выкатки строки релиза остаются `value` без списка, а повторный импорт тех же координат совпадёт по
--   байтам и ничего не исправит: нужен новый номер версии Core.
--
-- Запуск владельцем схемы одной транзакцией: psql -v ON_ERROR_STOP=1 -1 -f split-web-runtime-props.sql
-- Триггер неизменяемости снимка релиза выключается только на время этой транзакции.

ALTER TABLE core_release_properties DISABLE TRIGGER core_release_properties_immutable;
UPDATE core_release_properties SET type = 'value', enum_values = NULL WHERE type = 'enum';
ALTER TABLE core_release_properties ENABLE TRIGGER core_release_properties_immutable;

UPDATE properties SET type = 'value', enum_values = NULL, updated_at = now() WHERE type = 'enum';
