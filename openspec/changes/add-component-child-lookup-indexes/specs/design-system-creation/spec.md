## ADDED Requirements

### Requirement: Выборка дочерних строк при создании по индексу

Схема `ds-service` SHALL содержать индекс, первая колонка которого — ссылка на родителя, для каждой из ссылок, по которым создание дизайн-системы выбирает дочерние строки модели компонентов:

| Таблица | Колонка |
|---|---|
| `appearance_combination_members` | `appearance_combination_id` |
| `component_style_reference_styles` | `reference_id` |
| `variation_property_values` | `style_id` |
| `variation_property_values` | `appearance_id` |
| `appearance_variation_values` | `appearance_variation_id` |
| `component_style_reference_revisions` | `invariant_property_value_id` |
| `component_style_reference_revisions` | `variation_property_value_id` |
| `component_style_reference_revisions` | `style_combination_id` |
| `component_style_reference_revisions` | `target_appearance_id` |
| `appearance_combinations` | `appearance_id` |
| `style_combinations` | `appearance_id` |
| `invariant_property_values` | `appearance_id` |
| `style_combination_members` | `combination_id` |
| `property_variations` | `variation_id` |

`POST /api/projects/{projectId}/design-systems` MUST читать каждую таблицу списка полным проходом суммарно не больше одного раза, то есть не больше, чем на число её строк после создания, сколько бы дизайн-систем, включая удалённые, ни было в базе. Тело запроса, тело ответа и коды ответа не меняются.

#### Scenario: Индексы есть после миграций

- **WHEN** Flyway применяет миграции к пустой базе
- **THEN** для каждой пары «таблица — колонка» из списка в `pg_index` MUST существовать индекс этой таблицы, первая колонка которого — эта колонка.

#### Scenario: Создание не читает растущие таблицы целиком

- **WHEN** в базе уже есть несколько дизайн-систем со стартовыми компонентами, статистика собрана `ANALYZE`, и создаётся ещё одна дизайн-система
- **THEN** число строк, прочитанных полным проходом (`seq_tup_read` в `pg_stat_user_tables`) по каждой таблице из списка, MUST NOT превышать число строк этой таблицы после создания.
