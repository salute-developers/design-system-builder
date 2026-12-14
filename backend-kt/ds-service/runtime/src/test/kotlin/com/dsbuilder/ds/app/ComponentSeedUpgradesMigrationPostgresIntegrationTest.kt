package com.dsbuilder.ds.app

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.runTestApplication
import io.ktor.test.dispatcher.runTestWithRealTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

/**
 * Переносы исправлений сидов в дизайн-системы на прежних сидах: `V47__component_seed_upgrades.sql`
 * (`upgrade-component-seeds`) и `V52__component_seed_overlaps.sql` (`fix-web-qa-findings`).
 */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class ComponentSeedUpgradesMigrationPostgresIntegrationTest {
    @Test
    fun `the migration fixes untouched values of an older draft and keeps user edits`() = withService {
        val ids = ComponentSeedFixture.seed(database.jdbcUrl, database.username, database.password)
        val system = createDesignSystem("older")
        createTheme(system)
        listOf("Link", "Checkbox", "Switch", "IconButton", "Button", "Combobox").forEach {
            addComponent(system, ids, it)
        }
        // Значения прежних сидов.
        listOf("default", "secondary", "accent").forEach { setValue(system, "Link", "underlineBorderWidth", it, "0") }
        setValue(system, "Checkbox", "verticalPadding", "m", "1")
        setInvariant(system, "Switch", "disableAlpha", "1")
        setValue(system, "IconButton", "paddingStart", "xl", "20")
        setToken(system, "IconButton", "loadingBackgroundColor", "secondary", "text.default.primary")
        setValue(system, "Button", "valueMargin", "m", "2")
        addOldValue(system, "Combobox", "textFieldChipColor", "view", "default", "text.default.primary")
        // Правки пользователя: миграция их не трогает.
        setValue(system, "IconButton", "paddingStart", "l", "99")
        addOldValue(system, "Combobox", "textFieldChipBackground", "view", "default", "text.default.accent")
        val published = publish(system)

        migrate()
        listOf("default", "secondary", "accent", "clear").forEach {
            assertEquals("1", value(system, "Link", "underlineBorderWidth", it))
        }
        assertEquals("2", value(system, "Checkbox", "verticalPadding", "m"))
        assertEquals("0.4", invariant(system, "Switch", "disableAlpha"))
        assertEquals("28", value(system, "IconButton", "paddingStart", "xl"))
        assertEquals("99", value(system, "IconButton", "paddingStart", "l"), "правка пользователя сохранена")
        assertEquals(
            "surface.default.transparent-secondary",
            value(system, "IconButton", "loadingBackgroundColor", "secondary"),
        )
        assertEquals("4", value(system, "Button", "valueMargin", "m"))
        assertNull(value(system, "Combobox", "textFieldChipColor", "default", variation = "view"), "чип удалён")
        assertEquals("0", links(system, "Combobox", "textFieldChipColor", "view"), "связь без значений удалена")
        assertEquals(
            "text.default.accent",
            value(system, "Combobox", "textFieldChipBackground", "default", variation = "view"),
        )
        assertEquals("1", links(system, "Combobox", "textFieldChipBackground", "view"), "связь со значением осталась")
        assertEquals("1", value(system, "Checkbox", "verticalPadding", "m", version = published))
        assertEquals("1", invariant(system, "Switch", "disableAlpha", version = published))
        assertEquals(
            "text.default.primary",
            value(system, "Combobox", "textFieldChipColor", "default", variation = "view", version = published),
        )
        assertEquals("system", lastActor(system), "журнал черновика от системного автора")

        val markers = markers(system)
        migrate()
        assertEquals(markers, markers(system), "повторное выполнение ничего не пишет")
    }

    @Test
    fun `combinations are added only where the property had none`() = withService {
        val ids = ComponentSeedFixture.seed(database.jdbcUrl, database.username, database.password)
        val older = createDesignSystem("older")
        addComponent(older, ids, "RatingInput")
        removeCombinations(older, "RatingInput")
        val current = createDesignSystem("current")
        addComponent(current, ids, "RatingInput")
        val keys = combinationKeys(current)
        val declarations = declarations(current)

        migrate()
        assertEquals("44", combinations(older, "RatingInput"))
        assertEquals("44", combinations(current, "RatingInput"), "уже существующие пересечения не дублируются")
        assertEquals(keys, combinationKeys(older), "те же пересечения и значения, что у приложения")
        assertEquals(declarations, declarations(older), "объявления пересечений как при создании")
        combinationMembers(older).forEach { (key, members) ->
            assertEquals(members.map(UUID::fromString).sorted().joinToString(","), key, "ключ в порядке java.util.UUID")
        }
    }

    @Test
    fun `a missing new token, a removed component and a deleted design system are left as they are`() = withService {
        val ids = ComponentSeedFixture.seed(database.jdbcUrl, database.username, database.password)
        val system = createDesignSystem("tokenless")
        addComponent(system, ids, "IconButton")
        mapOf(
            "accent" to "text.on-dark.primary",
            "default" to "text.inverse.primary",
            "secondary" to "text.default.primary",
        ).forEach { (style, token) -> setToken(system, "IconButton", "loadingBackgroundColor", style, token) }
        val token = scalar(
            "SELECT token_id FROM token_revisions WHERE design_system_id = '$system' " +
                "AND name = 'surface.default.transparent-secondary' LIMIT 1",
        )
        val deleted = api("DELETE", "/api/design-systems/$system/tokens/$token")
        assertEquals(true, deleted.status.value in 200..299, deleted.bodyAsText())
        val removed = createDesignSystem("removed")
        addComponent(removed, ids, "Checkbox")
        setValue(removed, "Checkbox", "verticalPadding", "m", "1")
        val gone = api("DELETE", "/api/design-systems/$removed")
        assertEquals(true, gone.status.value in 200..299, gone.bodyAsText())
        val unlinked = createDesignSystem("unlinked")
        addComponent(unlinked, ids, "Checkbox")
        setValue(unlinked, "Checkbox", "verticalPadding", "m", "1")
        val link = scalar(
            "SELECT l.id FROM design_system_components l JOIN components c ON c.id = l.component_id " +
                "WHERE l.design_system_id = '$unlinked' AND c.name = 'Checkbox'",
        )
        val detached = api("DELETE", "/api/design-systems/$unlinked/design-system-components/$link")
        assertEquals(true, detached.status.value in 200..299, detached.bodyAsText())

        migrate()
        assertEquals("text.default.primary", value(system, "IconButton", "loadingBackgroundColor", "secondary"))
        assertEquals("surface.default.accent", value(system, "IconButton", "loadingBackgroundColor", "accent"))
        assertEquals("1", value(removed, "Checkbox", "verticalPadding", "m"))
        assertEquals("1", value(unlinked, "Checkbox", "verticalPadding", "m"), "удалённый компонент не меняется")
    }

    @Test
    fun `V52 removes untouched overridden values of SegmentGroup and Steps and keeps user edits`() = withService {
        val ids = ComponentSeedFixture.seed(database.jdbcUrl, database.username, database.password)
        val system = createDesignSystem("overlaps")
        createTheme(system)
        listOf("SegmentGroup", "Steps", "StepItem").forEach { addComponent(system, ids, it) }
        // Значение прежних сидов и правка пользователя: миграция удаляет только первое.
        addOldValue(system, "SegmentGroup", "groupFilledBackgroundColor", "view", "clear", "text.default.accent")
        addOldValue(system, "SegmentGroup", "groupFilledBackgroundColor", "view", "filled", "surface.default.accent")
        val published = publish(system)
        // Свойства Steps без значений в текущих сидах на стендах приносит API-мета ядра, а фикстура строит свойства по
        // сидам. Тестовое ядро их не знает и не дало бы опубликовать версию, поэтому значения добавляются после неё.
        listOf("dividerColor", "completedTitleColor").forEach { addProperty("Steps", it) }
        addOldValue(system, "Steps", "dividerColor", "view", "default", "surface.default.solid-default")
        addOldValue(system, "Steps", "dividerColor", "view", "accent", "surface.default.accent")
        addOldValue(system, "Steps", "completedTitleColor", "itemView", "default", "text.default.primary")

        migrate(OVERLAPS)
        assertNull(value(system, "Steps", "dividerColor", "default", variation = "view"))
        assertNull(value(system, "Steps", "dividerColor", "accent", variation = "view"))
        assertEquals("0", links(system, "Steps", "dividerColor", "view"), "связь без значений удалена")
        assertNull(value(system, "Steps", "completedTitleColor", "default", variation = "itemView"))
        assertEquals("0", links(system, "Steps", "completedTitleColor", "itemView"))
        assertNull(value(system, "SegmentGroup", "groupFilledBackgroundColor", "clear", variation = "view"))
        assertEquals(
            "surface.default.accent",
            value(system, "SegmentGroup", "groupFilledBackgroundColor", "filled", variation = "view"),
            "правка пользователя сохранена",
        )
        assertEquals(
            "1",
            links(system, "SegmentGroup", "groupFilledBackgroundColor", "view"),
            "связь со значением осталась",
        )
        assertEquals(
            "surface.default.transparent-secondary",
            value(system, "SegmentGroup", "groupFilledBackgroundColor", "true", variation = "filledBackground"),
        )
        assertEquals(
            "text.default.accent",
            value(
                system,
                "SegmentGroup",
                "groupFilledBackgroundColor",
                "clear",
                variation = "view",
                version = published,
            ),
            "опубликованная версия не меняется",
        )
        assertEquals("system", lastActor(system), "журнал черновика от системного автора")

        val markers = markers(system)
        migrate(OVERLAPS)
        assertEquals(markers, markers(system), "повторное выполнение ничего не пишет")
    }

    @Test
    fun `V52 keeps the view value of SegmentGroup without a filledBackground value`() = withService {
        val ids = ComponentSeedFixture.seed(database.jdbcUrl, database.username, database.password)
        val system = createDesignSystem("unfilled")
        addComponent(system, ids, "SegmentGroup")
        removeValues(system, "SegmentGroup", "groupFilledBackgroundColor", "filledBackground", "true")
        addOldValue(system, "SegmentGroup", "groupFilledBackgroundColor", "view", "clear", "text.default.accent")

        migrate(OVERLAPS)
        assertEquals(
            "text.default.accent",
            value(system, "SegmentGroup", "groupFilledBackgroundColor", "clear", variation = "view"),
        )
        assertEquals("1", links(system, "SegmentGroup", "groupFilledBackgroundColor", "view"))
    }

    @Test
    fun `V52 keeps an untouched value with a user platform adjustment`() = withService {
        val ids = ComponentSeedFixture.seed(database.jdbcUrl, database.username, database.password)
        val system = createDesignSystem("adjusted")
        listOf("Steps", "StepItem").forEach { addComponent(system, ids, it) }
        addProperty("Steps", "dividerColor")
        addOldValue(system, "Steps", "dividerColor", "view", "default", "surface.default.solid-default")
        addOldValue(system, "Steps", "dividerColor", "view", "accent", "surface.default.accent")
        // У прежнего сида поправок не было: поправку задал пользователь, значение с ней остаётся.
        addAdjustment(system, "Steps", "dividerColor", "accent", "var(--custom-divider)")

        migrate(OVERLAPS)
        assertNull(value(system, "Steps", "dividerColor", "default", variation = "view"))
        assertEquals(
            "surface.default.accent",
            value(system, "Steps", "dividerColor", "accent", variation = "view"),
            "значение с поправкой осталось",
        )
        assertEquals("1", links(system, "Steps", "dividerColor", "view"), "связь со значением осталась")
        assertEquals("var(--custom-divider)", adjustmentTemplate(system, "Steps", "dividerColor", "accent"))
    }

    // ── harness ────────────────────────────────────────────────────────────────────────────────────

    private lateinit var database: IsolatedPostgresDatabase
    private lateinit var client: HttpClient

    /** Выполняет SQL миграции одной транзакцией, как Flyway. */
    private fun migrate(migration: String = MIGRATION) {
        val sql = requireNotNull(javaClass.getResource("/dsbuilder/ds/db/migration/$migration")).readText()
        DriverManager.getConnection(database.jdbcUrl, database.username, database.password).use { connection ->
            connection.autoCommit = false
            connection.createStatement().use { it.execute(sql) }
            connection.commit()
        }
    }

    private fun valueRows(system: String, component: String, prop: String, style: String, variation: String?) =
        """
        SELECT v.id FROM variation_property_values v
        JOIN properties p ON p.id = v.property_id
        JOIN components c ON c.id = p.component_id
        JOIN style_revisions s ON s.style_id = v.style_id
        JOIN styles st ON st.id = v.style_id
        JOIN variation_revisions vr ON vr.variation_id = st.variation_id
        WHERE v.design_system_id = '$system' AND c.name = '$component' AND p.name = '$prop' AND s.name = '$style'
          ${variation?.let { "AND vr.name = '$it'" }.orEmpty()}
        """.trimIndent()

    private fun invariantRows(system: String, component: String, prop: String) =
        """
        SELECT v.id FROM invariant_property_values v
        JOIN properties p ON p.id = v.property_id
        JOIN components c ON c.id = v.component_id
        WHERE v.design_system_id = '$system' AND c.name = '$component' AND p.name = '$prop'
        """.trimIndent()

    private fun setValue(system: String, component: String, prop: String, style: String, value: String) = execute(
        "UPDATE variation_property_value_revisions SET token_id = NULL, value = '$value' " +
            "WHERE design_system_id = '$system' AND state_set_id = '$EMPTY_STATES' " +
            "AND variation_property_value_id IN (${valueRows(system, component, prop, style, null)})",
    )

    private fun setToken(system: String, component: String, prop: String, style: String, token: String) = execute(
        "UPDATE variation_property_value_revisions SET value = NULL, token_id = (${tokenId(system, token)}) " +
            "WHERE design_system_id = '$system' AND state_set_id = '$EMPTY_STATES' " +
            "AND variation_property_value_id IN (${valueRows(system, component, prop, style, null)})",
    )

    private fun setInvariant(system: String, component: String, prop: String, value: String) = execute(
        "UPDATE invariant_property_value_revisions SET token_id = NULL, value = '$value' " +
            "WHERE design_system_id = '$system' AND state_set_id = '$EMPTY_STATES' " +
            "AND invariant_property_value_id IN (${invariantRows(system, component, prop)})",
    )

    private fun tokenId(system: String, token: String) =
        "SELECT token_id FROM token_revisions WHERE design_system_id = '$system' AND name = '$token' LIMIT 1"

    /** Значение прежних сидов, которого нет в текущих: строка, редакция на границе компонента и связь с вариацией. */
    private fun addOldValue(
        system: String,
        component: String,
        prop: String,
        variation: String,
        style: String,
        token: String,
    ) = execute(
        """
        CREATE TEMP TABLE old_value AS
        SELECT gen_random_uuid() AS id, p.id AS property_id, st.id AS style_id, st.variation_id, a.id AS appearance_id,
               boundary.design_system_version_id, boundary.version_sequence_number
        FROM properties p
        JOIN components c ON c.id = p.component_id AND c.name = '$component'
        JOIN variations var ON var.component_id = c.id AND var.design_system_id = '$system'
        JOIN variation_revisions vr ON vr.variation_id = var.id AND vr.name = '$variation'
        JOIN styles st ON st.variation_id = var.id
        JOIN style_revisions sr ON sr.style_id = st.id AND sr.name = '$style'
        JOIN appearances a ON a.component_id = c.id AND a.design_system_id = '$system'
        JOIN LATERAL (
            SELECT r.design_system_version_id, r.version_sequence_number FROM variation_property_value_revisions r
            JOIN variation_property_values e ON e.id = r.variation_property_value_id
            WHERE e.appearance_id = a.id ORDER BY r.version_sequence_number LIMIT 1
        ) boundary ON true
        WHERE p.name = '$prop';
        INSERT INTO variation_property_values (id, property_id, style_id, appearance_id, design_system_id)
        SELECT id, property_id, style_id, appearance_id, '$system' FROM old_value;
        INSERT INTO variation_property_value_revisions (
            variation_property_value_id, design_system_id, design_system_version_id, version_sequence_number,
            token_id, value, position, state_set_id
        )
        SELECT id, '$system', design_system_version_id, version_sequence_number, (${tokenId(system, token)}), NULL, 0,
               '$EMPTY_STATES'
        FROM old_value;
        INSERT INTO property_variations (property_id, variation_id, design_system_id)
        SELECT property_id, variation_id, '$system' FROM old_value
        WHERE NOT EXISTS (
            SELECT 1 FROM property_variations pv
            WHERE pv.property_id = old_value.property_id AND pv.variation_id = old_value.variation_id
        );
        DROP TABLE old_value;
        """.trimIndent(),
    )

    /** Платформенная поправка `template` у значения без состояний; алиас платформы создаётся, если его нет. */
    private fun addAdjustment(system: String, component: String, prop: String, style: String, template: String) =
        execute(
            """
            INSERT INTO property_platform_params (property_id, platform, name)
            SELECT p.id, c.platform, '$prop' FROM properties p
            JOIN components c ON c.id = p.component_id
            WHERE c.name = '$component' AND p.name = '$prop'
              AND NOT EXISTS (SELECT 1 FROM property_platform_params pp WHERE pp.property_id = p.id);
            CREATE TEMP TABLE new_adjustment AS
            SELECT gen_random_uuid() AS id, v.id AS vpv_id, pp.id AS platform_param_id,
                   r.design_system_version_id, r.version_sequence_number
            FROM variation_property_values v
            JOIN variation_property_value_revisions r ON r.variation_property_value_id = v.id
            JOIN property_platform_params pp ON pp.property_id = v.property_id
            WHERE v.id IN (${valueRows(system, component, prop, style, null)})
            LIMIT 1;
            INSERT INTO variation_platform_param_adjustments (id, vpv_id, platform_param_id, design_system_id)
            SELECT id, vpv_id, platform_param_id, '$system' FROM new_adjustment;
            INSERT INTO variation_platform_param_adjustment_revisions (
                variation_platform_param_adjustment_id, design_system_id, design_system_version_id,
                version_sequence_number, value, template
            )
            SELECT id, '$system', design_system_version_id, version_sequence_number, NULL, '$template'
            FROM new_adjustment;
            DROP TABLE new_adjustment;
            """.trimIndent(),
        )

    private fun adjustmentTemplate(system: String, component: String, prop: String, style: String): String? =
        scalarOrNull(
            """
            SELECT latest.template FROM variation_platform_param_adjustments adjustment
            JOIN LATERAL (
                SELECT * FROM variation_platform_param_adjustment_revisions revision
                WHERE revision.variation_platform_param_adjustment_id = adjustment.id
                ORDER BY revision.version_sequence_number DESC LIMIT 1
            ) latest ON NOT latest.deleted
            WHERE adjustment.vpv_id IN (${valueRows(system, component, prop, style, null)})
            """.trimIndent(),
        )

    private fun addProperty(component: String, prop: String) = execute(
        "INSERT INTO properties (component_id, name, type) " +
            "SELECT id, '$prop', 'color'::property_type FROM components WHERE name = '$component' AND NOT EXISTS (" +
            "SELECT 1 FROM properties p WHERE p.component_id = components.id AND p.name = '$prop')",
    )

    private fun removeValues(system: String, component: String, prop: String, variation: String, style: String) =
        execute(
            """
            CREATE TEMP TABLE removed_values AS ${valueRows(system, component, prop, style, variation)};
            DELETE FROM variation_property_value_revisions
            WHERE variation_property_value_id IN (SELECT id FROM removed_values);
            DELETE FROM variation_property_values WHERE id IN (SELECT id FROM removed_values);
            DROP TABLE removed_values;
            """.trimIndent(),
        )

    private fun removeCombinations(system: String, component: String) = execute(
        """
        CREATE TEMP TABLE removed_combinations AS
            SELECT sc.id FROM style_combinations sc JOIN properties p ON p.id = sc.property_id
            JOIN components c ON c.id = p.component_id
            WHERE sc.design_system_id = '$system' AND c.name = '$component';
        DELETE FROM style_combination_member_revisions WHERE style_combination_member_id IN (
            SELECT id FROM style_combination_members WHERE combination_id IN (SELECT id FROM removed_combinations));
        DELETE FROM style_combination_members WHERE combination_id IN (SELECT id FROM removed_combinations);
        DELETE FROM style_combination_revisions WHERE style_combination_id IN (SELECT id FROM removed_combinations);
        DELETE FROM style_combinations WHERE id IN (SELECT id FROM removed_combinations);
        DROP TABLE removed_combinations;
        """.trimIndent(),
    )

    /** Значение (литерал или имя токена) последней редакции на границе версии [version]; null — удалено или нет. */
    private fun value(
        system: String,
        component: String,
        prop: String,
        style: String,
        variation: String? = null,
        version: String? = null,
    ) = latest(
        "variation_property_value_revisions",
        "variation_property_value_id",
        valueRows(system, component, prop, style, variation),
        system,
        version,
    )

    private fun invariant(system: String, component: String, prop: String, version: String? = null) = latest(
        "invariant_property_value_revisions",
        "invariant_property_value_id",
        invariantRows(system, component, prop),
        system,
        version,
    )

    private fun latest(table: String, entity: String, rows: String, system: String, version: String?): String? {
        val boundary = version?.let {
            "AND r.version_sequence_number <= (SELECT sequence_number FROM design_system_versions WHERE id = '$it')"
        }.orEmpty()
        return scalarOrNull(
            """
            SELECT CASE WHEN r.deleted THEN NULL ELSE COALESCE(r.value, (
                SELECT t.name FROM token_revisions t WHERE t.token_id = r.token_id
                ORDER BY t.version_sequence_number DESC LIMIT 1)) END
            FROM $table r
            WHERE r.design_system_id = '$system' AND r.$entity IN ($rows) AND r.state_set_id = '$EMPTY_STATES'
              $boundary
            ORDER BY r.version_sequence_number DESC, r.updated_at DESC LIMIT 1
            """.trimIndent(),
        )
    }

    private fun combinations(system: String, component: String): String = scalar(
        """
        SELECT count(*) FROM style_combinations sc
        JOIN properties p ON p.id = sc.property_id JOIN components c ON c.id = p.component_id
        JOIN LATERAL (SELECT deleted FROM style_combination_revisions r WHERE r.style_combination_id = sc.id
                      ORDER BY r.version_sequence_number DESC LIMIT 1) latest ON NOT latest.deleted
        WHERE sc.design_system_id = '$system' AND c.name = '$component'
        """.trimIndent(),
    )

    /** Пересечения: свойство, имена стилей ключа по алфавиту и значение (идентификаторы стилей у ДС свои). */
    private fun combinationKeys(system: String): String = scalar(
        """
        SELECT string_agg(p.name || ':' || named.key || '=' || r.value, ';' ORDER BY p.name, named.key)
        FROM style_combinations sc
        JOIN properties p ON p.id = sc.property_id
        JOIN LATERAL (SELECT * FROM style_combination_revisions r WHERE r.style_combination_id = sc.id
                      ORDER BY r.version_sequence_number DESC LIMIT 1) r ON NOT r.deleted
        JOIN LATERAL (
            SELECT string_agg(name, ',' ORDER BY name) AS key
            FROM (SELECT (SELECT name FROM style_revisions sr WHERE sr.style_id = part::uuid LIMIT 1) AS name
                  FROM unnest(string_to_array(r.combination_key, ',')) AS parts(part)) names
        ) named ON true
        WHERE sc.design_system_id = '$system'
        """.trimIndent(),
    )

    /** Объявленные пересечения по позиции: имена стилей по алфавиту и признак порядка участников по ключу. */
    private fun declarations(system: String): String = scalar(
        """
        SELECT string_agg(names.key || '@' || latest.position, ';' ORDER BY latest.position)
        FROM appearance_combinations entity
        JOIN LATERAL (SELECT * FROM appearance_combination_revisions r WHERE r.appearance_combination_id = entity.id
                      ORDER BY r.version_sequence_number DESC LIMIT 1) latest ON NOT latest.deleted
        JOIN LATERAL (
            SELECT string_agg(sr.name, ',' ORDER BY sr.name) AS key,
                   bool_and(mr.position = array_position(string_to_array(latest.combination_key, ','), mr.style_id::text) - 1)
                       AS ordered
            FROM appearance_combination_members member
            JOIN appearance_combination_member_revisions mr ON mr.appearance_combination_member_id = member.id
            JOIN style_revisions sr ON sr.style_id = mr.style_id
            WHERE member.appearance_combination_id = entity.id
        ) names ON names.ordered
        WHERE entity.design_system_id = '$system'
        """.trimIndent(),
    )

    /** Ключи пересечений `valueGap*` и идентификаторы стилей их участников. */
    private fun combinationMembers(system: String): List<Pair<String, List<String>>> =
        DriverManager.getConnection(database.jdbcUrl, database.username, database.password).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(
                    """
                    SELECT r.combination_key, string_agg(mr.style_id::text, ',')
                    FROM style_combinations sc
                    JOIN properties p ON p.id = sc.property_id AND p.name LIKE 'valueGap%'
                    JOIN style_combination_revisions r ON r.style_combination_id = sc.id
                    JOIN style_combination_members m ON m.combination_id = sc.id
                    JOIN style_combination_member_revisions mr ON mr.style_combination_member_id = m.id
                    WHERE sc.design_system_id = '$system'
                    GROUP BY sc.id, r.combination_key
                    """.trimIndent(),
                ).use { rows ->
                    buildList { while (rows.next()) add(rows.getString(1) to rows.getString(2).split(",")) }
                }
            }
        }

    private fun links(system: String, component: String, prop: String, variation: String): String = scalar(
        """
        SELECT count(*) FROM property_variations pv
        JOIN properties p ON p.id = pv.property_id JOIN components c ON c.id = p.component_id
        JOIN variation_revisions vr ON vr.variation_id = pv.variation_id
        WHERE pv.design_system_id = '$system' AND c.name = '$component' AND p.name = '$prop' AND vr.name = '$variation'
        """.trimIndent(),
    )

    private fun lastActor(system: String): String = scalar(
        "SELECT actor_id FROM draft_transaction_markers WHERE design_system_id = '$system' " +
            "ORDER BY created_at DESC LIMIT 1",
    )

    private fun markers(system: String): String =
        scalar("SELECT count(*) FROM draft_transaction_markers WHERE design_system_id = '$system'")

    private suspend fun publish(system: String): String {
        val draft = "SELECT %s FROM design_system_versions WHERE design_system_id = '$system' AND status = 'draft'"
        val draftId = scalar(draft.format("id::text"))
        val response = api(
            "POST",
            "/api/design-systems/$system/versions",
            """{"draftId":"$draftId","draftRevision":${scalar(draft.format("resolved_draft_revision(id)::text"))},""" +
                """"version":"1.0.0","changelog":"fixture"}""",
        )
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        return draftId
    }

    private fun withService(body: suspend ComponentSeedUpgradesMigrationPostgresIntegrationTest.() -> Unit) {
        IsolatedPostgresDatabase.create().use { postgres ->
            database = postgres
            runTestWithRealTime(timeout = 300.seconds) {
                runTestApplication {
                    application { partialCatalogModule(configuration(postgres)) }
                    this@ComponentSeedUpgradesMigrationPostgresIntegrationTest.client = client
                    body()
                }
            }
        }
    }

    private suspend fun createDesignSystem(name: String): String {
        val created = api("POST", "/api/design-systems", """{"name":"$name","projectName":"$name"}""")
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        importFixtureCore(database)
        return Json.parseToJsonElement(created.bodyAsText()).jsonObject.getValue("id").jsonPrimitive.content
    }

    private suspend fun createTheme(system: String) {
        val theme = api("POST", "/api/design-systems/$system/tenants", """{"name":"first"}""")
        assertEquals(HttpStatusCode.Created, theme.status, theme.bodyAsText())
    }

    private suspend fun addComponent(system: String, ids: Map<String, UUID>, name: String) {
        val added = api(
            "POST",
            "/api/design-systems/$system/design-system-components",
            """{"componentId":"${ids.getValue(name)}","fromTemplate":true}""",
        )
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())
    }

    private suspend fun api(method: String, path: String, body: String? = null) =
        client.request(path) {
            this.method = HttpMethod.parse(method)
            header("X-Actor-Type", "user")
            header("X-User-Id", "seed-owner")
            header("X-Project-Id", "seed-project")
            header("X-Project-Role", "owner")
            header("Idempotency-Key", UUID.randomUUID().toString())
            body?.let {
                contentType(ContentType.Application.Json)
                setBody(it)
            }
        }

    private fun configuration(database: IsolatedPostgresDatabase) = DsServiceConfiguration(
        0, database.jdbcUrl, database.username, database.password, 4, 5_000, null, true, false, null,
    )

    private fun scalar(sql: String): String = requireNotNull(scalarOrNull(sql)) { sql }

    private fun scalarOrNull(sql: String): String? =
        DriverManager.getConnection(database.jdbcUrl, database.username, database.password).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(sql).use { rows -> if (rows.next()) rows.getString(1) else null }
            }
        }

    /** Данные прежних сидов: триггеры версий не дают переписать прошлое, поэтому они отключаются. */
    private fun execute(sql: String) {
        DriverManager.getConnection(database.jdbcUrl, database.username, database.password).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("SET session_replication_role = replica")
                statement.execute(sql)
            }
        }
    }

    private companion object {
        const val MIGRATION = "V47__component_seed_upgrades.sql"
        const val OVERLAPS = "V52__component_seed_overlaps.sql"
        const val EMPTY_STATES = "00000000-0000-4000-8000-0000000000ff"
    }
}
