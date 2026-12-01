-- Аварийный откат изменения runtime-props-collision-guard перед возвратом образа ds-service на версию без проверки
-- вариаций по пропсам ядра. Прежняя версия колонку `core_props` не читает, поэтому достаточно её удалить; проверка
-- без данных не применяется. `core_releases.normalized_meta` неизменяема и сохраняет `coreProps`: повторный импорт
-- той же версии Core совпадёт по байтам и данные не восстановит, нужна новая версия Core.
--
-- Запуск владельцем схемы: psql -v ON_ERROR_STOP=1 -1 -f runtime-props-collision-guard.sql

ALTER TABLE core_release_components DROP CONSTRAINT IF EXISTS core_release_components_core_props_check;
ALTER TABLE core_release_components DROP COLUMN IF EXISTS core_props;
