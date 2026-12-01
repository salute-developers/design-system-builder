-- Упорядоченный список допустимых значений свойства `enum` (change split-web-runtime-props). Действующий для
-- дизайн-системы список хранится в снимке выбранного релиза Core (`core_release_properties`); в общем каталоге он
-- записывается при создании свойства импортом и дальше не меняется. Список есть тогда и только тогда, когда тип
-- `enum`, и он не пуст. Выбранные значения лежат в существующих таблицах значений литеральной строкой, как у `value`.
-- Снимок `migration-snapshot` создан до появления `enum`, поэтому колонки добавляются без заполнения; ALTER TABLE на
-- построчный триггер неизменяемости релиза не влияет.
ALTER TABLE properties ADD COLUMN enum_values text[];

ALTER TABLE properties ADD CONSTRAINT properties_enum_values_check CHECK (
    (type = 'enum' AND enum_values IS NOT NULL AND cardinality(enum_values) > 0)
    OR (type <> 'enum' AND enum_values IS NULL)
);

ALTER TABLE core_release_properties ADD COLUMN enum_values text[];

ALTER TABLE core_release_properties ADD CONSTRAINT core_release_properties_enum_values_check CHECK (
    (type = 'enum' AND enum_values IS NOT NULL AND cardinality(enum_values) > 0)
    OR (type <> 'enum' AND enum_values IS NULL)
);

-- Пропсы корня web-компонента ядра в снимке релиза Core (change runtime-props-collision-guard): массив
-- `{ name, kind, values? }` из `coreProps` API-меты; `kind` — `string`, `literals`, `boolean` или `other`. По нему
-- ds-service проверяет, что вариация не отдаёт ядру имя стиля, которого проп с тем же именем не принимает. `NULL` —
-- данных нет (релизы до изменения, компоненты без конфига ядра, нативные платформы): проверка не применяется.
ALTER TABLE core_release_components ADD COLUMN core_props jsonb;

ALTER TABLE core_release_components ADD CONSTRAINT core_release_components_core_props_check CHECK (
    core_props IS NULL OR jsonb_typeof(core_props) = 'array'
);
