package com.dsbuilder.ds.app

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.dsbuilder.ds.components.data.GeneratedDesignSystemComponentInitializer
import com.dsbuilder.ds.tokens.data.GeneratedTokenDefinitionInitializer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.Transaction
import org.jetbrains.exposed.v1.core.statements.BatchInsertStatement
import org.jetbrains.exposed.v1.core.statements.StatementContext
import org.jetbrains.exposed.v1.core.statements.StatementInterceptor
import org.jetbrains.exposed.v1.core.statements.api.PreparedStatementApi
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

/** Полный каталог записывается пакетно, повтор не создаёт копий, поздний отказ откатывает все таблицы. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class GeneratedComponentInitializationPostgresIntegrationTest {
    @Test
    fun `full component initialization batches rows and remains repeatable`() = withFixture { database, id ->
        val initializer = GeneratedDesignSystemComponentInitializer()
        var batches = 0
        transaction(database) {
            registerInterceptor(object : StatementInterceptor {
                override fun afterExecution(
                    transaction: Transaction,
                    contexts: List<StatementContext>,
                    executedStatement: PreparedStatementApi,
                ) {
                    if (contexts.any { it.statement is BatchInsertStatement }) batches++
                }
            })
            runBlocking { initializer.initialize(id) }
        }
        // Связи свойств с осями не имеют редакций: на них приходятся только пакеты устойчивых строк.
        assertEquals(
            expected.values.sumOf { (it + 249) / 250 } * 2 + (propertyVariationCount + 249) / 250,
            batches,
        )
        assertCounts(database)
        transaction(database) { runBlocking { initializer.initialize(id) } }
        assertCounts(database)
    }

    @Test
    fun `late component revision failure rolls back all stable rows and revisions`() = withFixture { database, id ->
        transaction(database) {
            exec(
                """
                CREATE FUNCTION fail_component_batch() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'}
                BEGIN
                    IF (SELECT count(*) FROM variation_property_value_revisions) >= 300 THEN
                        RAISE EXCEPTION 'injected_component_failure';
                    END IF;
                    RETURN NEW;
                END; ${'$'}${'$'};
                CREATE TRIGGER fail_component_batch BEFORE INSERT ON variation_property_value_revisions
                FOR EACH ROW EXECUTE FUNCTION fail_component_batch();
                """.trimIndent(),
            )
        }
        val initializer = GeneratedDesignSystemComponentInitializer()
        val failure = assertFails {
            transaction(database) {
                maxAttempts = 1
                runBlocking { initializer.initialize(id) }
            }
        }
        assertTrue(failure.toString().contains("injected_component_failure"))
        assertCounts(database, empty = true)
        transaction(database) {
            exec("DROP TRIGGER fail_component_batch ON variation_property_value_revisions")
            exec("DROP FUNCTION fail_component_batch()")
            runBlocking { initializer.initialize(id) }
        }
        assertCounts(database)
    }

    @Test
    fun `a seed property missing in the database is skipped with a warning and the rest is written`() =
        withFixture(omit = setOf("TextField" to "height")) { database, id ->
            val textField = "(SELECT id FROM components WHERE name = 'TextField' AND platform = 'web')"
            val logger = LoggerFactory.getLogger(GeneratedDesignSystemComponentInitializer::class.java) as Logger
            val appender = ListAppender<ILoggingEvent>().also { it.start() }
            logger.addAppender(appender)
            try {
                transaction(database) { runBlocking { GeneratedDesignSystemComponentInitializer().initialize(id) } }
            } finally {
                logger.detachAppender(appender)
            }

            fun count(sql: String) = transaction(database) {
                var result = 0
                exec(sql) { rows ->
                    check(rows.next())
                    result = rows.getInt(1)
                }
                result
            }
            assertEquals(
                expected.getValue("design_system_components"),
                count("SELECT count(*) FROM design_system_components"),
            )
            assertEquals(2, count("SELECT count(*) FROM appearances WHERE component_id = $textField"))
            val textFieldValues = count(
                "SELECT count(*) FROM variation_property_values v JOIN appearances a ON a.id = v.appearance_id " +
                    "WHERE a.component_id = $textField",
            )
            assertTrue(textFieldValues > 0)
            assertEquals(
                0,
                count(
                    "SELECT count(*) FROM properties p WHERE p.component_id = $textField AND p.name = 'height'",
                ),
            )
            val warnings = appender.list.filter { it.level == Level.WARN }.map { it.formattedMessage }
            assertTrue(warnings.any { "TextField.height" in it }, warnings.toString())
        }

    private fun assertCounts(database: Database, empty: Boolean = false) = transaction(database) {
        expected.forEach { (stable, count) ->
            listOf(stable, revisions.getValue(stable)).forEach { table ->
                exec("SELECT count(*) FROM $table") {
                    check(it.next())
                    assertEquals(if (empty) 0 else count, it.getInt(1), table)
                }
            }
        }
    }

    private fun withFixture(omit: Set<Pair<String, String>> = emptySet(), block: (Database, UUID) -> Unit) {
        IsolatedPostgresDatabase.create().use { postgres ->
            ComponentSeedFixture.seed(postgres.jdbcUrl, postgres.username, postgres.password, omit)
            val database = Database.connect(postgres.jdbcUrl, user = postgres.username, password = postgres.password)
            val id = UUID.randomUUID()
            transaction(database) {
                exec("INSERT INTO design_systems(id, project_name, project_id) VALUES ('$id', 'components', 'project')")
                exec(
                    "INSERT INTO design_system_versions(" +
                        "design_system_id, status, sequence_number, revision, published_at) " +
                        "VALUES ('$id', 'baseline', 0, 0, NULL)",
                )
                runBlocking { GeneratedTokenDefinitionInitializer().initialize(id) }
            }
            block(database, id)
        }
    }

    private val expected: Map<String, Int> by lazy {
        val components = requireNotNull(javaClass.getResourceAsStream("/dsbuilder/ds/seeds/component-seeds.json"))
            .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject.getValue("components").jsonArray }
            .map { it.jsonObject }
        val appearances = components.flatMap { it.items("appearances") }
        val variants = appearances.flatMap { appearance ->
            appearance["values"]?.jsonObject?.values.orEmpty().flatMap { axis ->
                axis.jsonObject.values.flatMap { it.jsonArray }.map { it.jsonObject }
            }
        }
        val invariants = appearances.flatMap { it.items("invariants") }
        val combinations = appearances.flatMap { it.items("combinations") }
        // Объявленные пересечения: одно на набор стилей конфигурации.
        val declarations = appearances.flatMap { appearance ->
            appearance.items("combinations").map { it.getValue("styles").jsonObject }.distinct()
        }
        val axes = components.flatMap { component ->
            component.items("appearances").flatMap { appearance ->
                val declared = appearance["variations"]?.jsonArray?.toSet()
                component.items("variations").filter { declared == null || it["name"] in declared }
            }
        }
        // Конфигурация шаблона без вариации `view` получает ось `view` со значением `default`, а шаблон — эту вариацию.
        val withoutView = components.associateWith { component ->
            component.items("appearances").count { appearance ->
                val declared = appearance["variations"]?.jsonArray?.map { it.jsonPrimitive.content }
                    ?: component.items("variations").map { it.getValue("name").jsonPrimitive.content }
                "view" !in declared
            }
        }
        check(components.none { component -> withoutView.getValue(component) > 0 && component.hasView() }) {
            "Счёт ниже не учитывает шаблон с вариацией view, которую объявляют не все конфигурации"
        }
        val viewVariations = withoutView.values.count { it > 0 }
        val viewAxes = withoutView.values.sum()
        mapOf(
            "design_system_components" to components.size,
            "variations" to components.sumOf { it.items("variations").size } + viewVariations,
            "styles" to components.sumOf { component ->
                component.items("variations").sumOf { it.items("styles").size }
            } + viewVariations,
            "appearances" to appearances.size,
            "appearance_variations" to axes.size + viewAxes,
            "appearance_variation_values" to axes.sumOf { it.items("styles").size } + viewAxes,
            "variation_property_values" to variants.size,
            "invariant_property_values" to invariants.size,
            "variation_platform_param_adjustments" to variants.sumOf { it.items("adjust").size },
            "invariant_platform_param_adjustments" to invariants.sumOf { it.items("adjust").size },
            "style_combinations" to combinations.size,
            "style_combination_members" to combinations.sumOf { it.getValue("styles").jsonObject.size },
            "appearance_combinations" to declarations.size,
            "appearance_combination_members" to declarations.sumOf { it.size },
        )
    }

    private val propertyVariationCount: Int by lazy {
        requireNotNull(javaClass.getResourceAsStream("/dsbuilder/ds/seeds/component-seeds.json"))
            .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject.getValue("components").jsonArray }
            .sumOf { component ->
                component.jsonObject.items("propertyVariations")
                    .map { it.getValue("property") to it.getValue("variation") }.distinct().size
            }
    }

    private fun JsonObject.items(name: String): List<JsonObject> = this[name]?.jsonArray.orEmpty().map { it.jsonObject }

    private fun JsonObject.hasView(): Boolean =
        items("variations").any { it.getValue("name").jsonPrimitive.content.equals("view", ignoreCase = true) }

    private val revisions = mapOf(
        "design_system_components" to "design_system_component_revisions",
        "variations" to "variation_revisions",
        "styles" to "style_revisions",
        "appearances" to "appearance_revisions",
        "appearance_variations" to "appearance_variation_revisions",
        "appearance_variation_values" to "appearance_variation_value_revisions",
        "variation_property_values" to "variation_property_value_revisions",
        "invariant_property_values" to "invariant_property_value_revisions",
        "variation_platform_param_adjustments" to "variation_platform_param_adjustment_revisions",
        "invariant_platform_param_adjustments" to "invariant_platform_param_adjustment_revisions",
        "style_combinations" to "style_combination_revisions",
        "style_combination_members" to "style_combination_member_revisions",
        "appearance_combinations" to "appearance_combination_revisions",
        "appearance_combination_members" to "appearance_combination_member_revisions",
    )
}
