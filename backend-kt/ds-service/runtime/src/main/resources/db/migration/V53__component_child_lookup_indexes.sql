-- Выборки дочерних строк модели компонентов по родителю (change add-component-child-lookup-indexes): после V7
-- у этих таблиц нет индекса, начинающегося со ссылки на родителя, и создание дизайн-системы читало их целиком
-- тысячи раз; время создания росло с числом дизайн-систем в базе, включая удалённые. Источник редакции ссылки
-- на стиль заполнен ровно один (csr_revision_single_source_check), а цель пуста только у удалённых редакций,
-- поэтому их индексы частичные. Данные не меняются.
--
-- Выкат: миграция ждёт блокировку каждой таблицы не дольше lock_timeout; долгая запись (например, создание
-- дизайн-системы) откатывает всю V53 с 55P03, и сервис не стартует. Выкатывать при паузе записи, дождавшись
-- открытых транзакций; после 55P03 перезапуск применяет V53 заново, частичных индексов не остаётся.
--
-- Откат: прежний код с индексами работает, при откате приложения их не удалять. DROP INDEX оставляет V53
-- в истории Flyway, и повторный выкат индексы не создаст; если удалять всё же нужно, то вместе со строкой
--   DELETE FROM flyway_schema_history WHERE version = '53';
-- и командами:
--   DROP INDEX IF EXISTS appearance_combination_members_combination_idx;
--   DROP INDEX IF EXISTS component_style_reference_styles_reference_idx;
--   DROP INDEX IF EXISTS variation_property_values_style_idx;
--   DROP INDEX IF EXISTS variation_property_values_appearance_idx;
--   DROP INDEX IF EXISTS appearance_variation_values_variation_idx;
--   DROP INDEX IF EXISTS csrr_invariant_value_idx;
--   DROP INDEX IF EXISTS csrr_variation_value_idx;
--   DROP INDEX IF EXISTS csrr_style_combination_idx;
--   DROP INDEX IF EXISTS csrr_target_appearance_idx;
--   DROP INDEX IF EXISTS appearance_combinations_appearance_idx;
--   DROP INDEX IF EXISTS style_combinations_appearance_idx;
--   DROP INDEX IF EXISTS invariant_property_values_appearance_idx;
--   DROP INDEX IF EXISTS style_combination_members_combination_idx;
--   DROP INDEX IF EXISTS property_variations_variation_idx;
SET LOCAL lock_timeout = '5s';

CREATE INDEX IF NOT EXISTS appearance_combination_members_combination_idx
    ON appearance_combination_members (appearance_combination_id);
CREATE INDEX IF NOT EXISTS component_style_reference_styles_reference_idx
    ON component_style_reference_styles (reference_id);
CREATE INDEX IF NOT EXISTS variation_property_values_style_idx ON variation_property_values (style_id);
CREATE INDEX IF NOT EXISTS variation_property_values_appearance_idx ON variation_property_values (appearance_id);
CREATE INDEX IF NOT EXISTS appearance_variation_values_variation_idx
    ON appearance_variation_values (appearance_variation_id);
CREATE INDEX IF NOT EXISTS csrr_invariant_value_idx ON component_style_reference_revisions (invariant_property_value_id)
    WHERE invariant_property_value_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS csrr_variation_value_idx ON component_style_reference_revisions (variation_property_value_id)
    WHERE variation_property_value_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS csrr_style_combination_idx ON component_style_reference_revisions (style_combination_id)
    WHERE style_combination_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS csrr_target_appearance_idx ON component_style_reference_revisions (target_appearance_id)
    WHERE target_appearance_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS appearance_combinations_appearance_idx ON appearance_combinations (appearance_id);
CREATE INDEX IF NOT EXISTS style_combinations_appearance_idx ON style_combinations (appearance_id);
CREATE INDEX IF NOT EXISTS invariant_property_values_appearance_idx ON invariant_property_values (appearance_id);
CREATE INDEX IF NOT EXISTS style_combination_members_combination_idx ON style_combination_members (combination_id);
CREATE INDEX IF NOT EXISTS property_variations_variation_idx ON property_variations (variation_id);
