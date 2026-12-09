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
import kotlin.time.Duration.Companion.seconds

/** Токены подсветки кода `syntax.*` у новых дизайн-систем из сидов и у прежних — миграцией V43. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class SyntaxTokensMigrationPostgresIntegrationTest {
    @Test
    fun `a new design system gets syntax tokens, theme values and CodeArea references from seeds`() = withService {
        val ids = ComponentSeedFixture.seed(database.jdbcUrl, database.username, database.password)
        val system = createDesignSystem("fresh")
        val tenant = createTheme(system)
        addCodeArea(system, ids)

        assertEquals("72", syntaxTokenCount(system))
        assertEquals("432", syntaxValueCount(tenant))
        assertSyntaxValues(tenant)
        assertEquals("12", codeAreaReferences(system), "по 6 цветов в двух конфигурациях")
    }

    @Test
    fun `the migration adds syntax tokens to an older draft once and keeps user colors`() = withService {
        val ids = ComponentSeedFixture.seed(database.jdbcUrl, database.username, database.password)
        val system = createDesignSystem("older")
        val tenant = createTheme(system)
        addCodeArea(system, ids)
        makeOlder(system)
        assertEquals("0", syntaxTokenCount(system))
        assertEquals("0", codeAreaReferences(system))
        val published = publish(system)
        // Тема второго черновика: её значения журнал сравнивает с основами создания.
        val draftTheme = createTheme(system, "second")
        // Пользователь поменял один цвет подсветки: задача его не трогает.
        execute(
            """
            UPDATE variation_property_value_revisions SET value = '#123456'
            WHERE design_system_id = '$system' AND variation_property_value_id IN (
                SELECT v.id FROM variation_property_values v JOIN properties p ON p.id = v.property_id
                WHERE v.design_system_id = '$system' AND p.name = 'syntaxRed'
            )
            """.trimIndent(),
            withoutTriggers = true,
        )

        migrate()
        assertEquals("72", syntaxTokenCount(system))
        assertEquals("432", syntaxValueCount(tenant))
        assertEquals("432", syntaxValueCount(draftTheme))
        assertSyntaxValues(tenant)
        assertSyntaxValues(draftTheme)
        assertEquals("0", syntaxTokenCount(system, version = "baseline"), "токены пишутся только в черновик")
        assertEquals(
            "0",
            scalar(
                "SELECT count(*) FROM token_revisions WHERE design_system_version_id = '$published' " +
                    "AND name LIKE 'syntax.%'",
            ),
            "опубликованная версия не меняется",
        )
        assertEquals("432", syntaxBaselineCount(draftTheme), "тема черновика получает основы создания")
        assertEquals("0", syntaxBaselineCount(tenant), "тема из публикации основ создания не получает")
        assertEquals("10", codeAreaReferences(system), "по 5 нетронутых цветов в двух конфигурациях")
        assertEquals(
            "#123456",
            scalar(
                """
                SELECT r.value FROM variation_property_value_revisions r
                JOIN variation_property_values v ON v.id = r.variation_property_value_id
                JOIN properties p ON p.id = v.property_id
                WHERE v.design_system_id = '$system' AND p.name = 'syntaxRed'
                ORDER BY r.version_sequence_number DESC LIMIT 1
                """.trimIndent(),
            ),
        )
        assertEquals(
            "Syntax",
            scalar(
                "SELECT r.label FROM token_group_revisions r JOIN token_groups g ON g.id = r.group_id " +
                    "JOIN design_system_versions v ON v.id = r.design_system_version_id " +
                    "WHERE g.design_system_id = '$system' AND r.code = 'syntax' AND v.status = 'draft' LIMIT 1",
            ),
            "раздел Syntax создан миграцией в черновике",
        )

        // Миграция пишет те же значения, что и создание темы приложением, включая форму ссылки на палитру.
        val fresh = createTheme(createDesignSystem("reference"))
        assertEquals(syntaxThemeValues(fresh), syntaxThemeValues(tenant))
        assertEquals(syntaxThemeValues(fresh), syntaxThemeValues(draftTheme))

        val markers = scalar("SELECT count(*) FROM draft_transaction_markers WHERE design_system_id = '$system'")
        migrate()
        assertEquals(
            markers,
            scalar("SELECT count(*) FROM draft_transaction_markers WHERE design_system_id = '$system'"),
            "повторный запуск ничего не пишет",
        )
    }

    @Test
    fun `a syntax token deleted by the user is not created again`() = withService {
        ComponentSeedFixture.seed(database.jdbcUrl, database.username, database.password)
        val system = createDesignSystem("deleted")
        createTheme(system)
        val token = scalar(
            "SELECT t.id FROM tokens t JOIN token_revisions r ON r.token_id = t.id " +
                "WHERE t.design_system_id = '$system' AND r.name = 'syntax.default.pink' LIMIT 1",
        )
        val deleted = api("DELETE", "/api/design-systems/$system/tokens/$token")
        assertEquals(true, deleted.status.value in 200..299, deleted.bodyAsText())

        migrate()
        assertEquals("71", syntaxTokenCount(system))
    }

    @Test
    fun `a deleted design system is left as it is`() = withService {
        ComponentSeedFixture.seed(database.jdbcUrl, database.username, database.password)
        val system = createDesignSystem("removed")
        createTheme(system)
        makeOlder(system)
        val removed = api("DELETE", "/api/design-systems/$system")
        assertEquals(true, removed.status.value in 200..299, removed.bodyAsText())

        migrate()
        assertEquals("0", syntaxTokenCount(system))
    }

    // ── harness ────────────────────────────────────────────────────────────────────────────────────

    private lateinit var database: IsolatedPostgresDatabase
    private lateinit var client: HttpClient

    /** Выполняет SQL миграции одной транзакцией, как Flyway. */
    private fun migrate() {
        val sql = requireNotNull(javaClass.getResource("/dsbuilder/ds/db/migration/V43__syntax_tokens_backfill.sql"))
            .readText()
        DriverManager.getConnection(database.jdbcUrl, database.username, database.password).use { connection ->
            connection.autoCommit = false
            connection.createStatement().use { it.execute(sql) }
            connection.commit()
        }
    }

    /** Дизайн-система «до изменения»: без токенов `syntax.*` и их значений, CodeArea с литералами прежних сидов. */
    private fun makeOlder(system: String) {
        val literals = mapOf(
            "syntaxYellow" to "#F3A912",
            "syntaxOrange" to "#FFB38A",
            "syntaxPink" to "#FF4791",
            "syntaxSpring" to "#C5FC5F",
            "syntaxSkyBlue" to "#8AE6FF",
            "syntaxRed" to "#FF8F9A",
        )
        literals.forEach { (property, literal) ->
            execute(
                """
                UPDATE variation_property_value_revisions SET token_id = NULL, value = '$literal'
                WHERE design_system_id = '$system' AND variation_property_value_id IN (
                    SELECT v.id FROM variation_property_values v JOIN properties p ON p.id = v.property_id
                    WHERE v.design_system_id = '$system' AND p.name = '$property'
                )
                """.trimIndent(),
                withoutTriggers = true,
            )
        }
        val syntaxTokens =
            "SELECT token_id FROM token_revisions WHERE design_system_id = '$system' AND name LIKE 'syntax.%'"
        execute(
            """
            DELETE FROM token_value_creation_baselines WHERE token_value_id IN (
                SELECT id FROM token_values WHERE token_id IN ($syntaxTokens));
            DELETE FROM token_value_revisions WHERE token_value_id IN (
                SELECT id FROM token_values WHERE token_id IN ($syntaxTokens));
            DELETE FROM token_values WHERE token_id IN ($syntaxTokens);
            CREATE TEMP TABLE removed AS $syntaxTokens;
            DELETE FROM token_revisions WHERE token_id IN (SELECT token_id FROM removed);
            DELETE FROM tokens WHERE id IN (SELECT token_id FROM removed);
            CREATE TEMP TABLE removed_groups AS
                SELECT DISTINCT group_id FROM token_group_revisions
                WHERE design_system_id = '$system' AND (code = 'syntax' OR parent_id IN (
                    SELECT group_id FROM token_group_revisions WHERE design_system_id = '$system' AND code = 'syntax'));
            DELETE FROM token_group_revisions WHERE group_id IN (SELECT group_id FROM removed_groups);
            DELETE FROM token_groups WHERE id IN (SELECT group_id FROM removed_groups);
            """.trimIndent(),
            withoutTriggers = true,
        )
    }

    private fun syntaxTokenCount(system: String, version: String = "draft"): String = scalar(
        """
        SELECT count(DISTINCT r.token_id) FROM token_revisions r
        JOIN design_system_versions v ON v.id = r.design_system_version_id
        WHERE r.design_system_id = '$system' AND r.name LIKE 'syntax.%' AND NOT r.deleted
          AND r.token_id NOT IN (SELECT token_id FROM token_revisions WHERE design_system_id = '$system' AND deleted)
          AND (v.status = '$version' OR ('$version' = 'draft' AND v.status IN ('baseline', 'draft')))
        """.trimIndent(),
    )

    private fun syntaxBaselineCount(tenant: String): String = scalar(
        "SELECT count(*) FROM token_value_creation_baselines b JOIN token_values v ON v.id = b.token_value_id " +
            "JOIN token_revisions r ON r.token_id = v.token_id " +
            "WHERE v.tenant_id = '$tenant' AND r.name LIKE 'syntax.%'",
    )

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

    /** Значения как в сиде: базовые цвета — ссылки на палитру, состояния — литералы sdds_serv. */
    private fun assertSyntaxValues(tenant: String) {
        assertEquals(
            "144",
            scalar(
                """
                SELECT count(*) FROM token_values v
                JOIN LATERAL (SELECT name FROM token_revisions WHERE token_id = v.token_id
                              ORDER BY version_sequence_number DESC LIMIT 1) r ON true
                JOIN LATERAL (SELECT palette_id FROM token_value_revisions WHERE token_value_id = v.id
                              ORDER BY version_sequence_number DESC LIMIT 1) rv ON true
                WHERE v.tenant_id = '$tenant' AND r.name LIKE 'syntax.%' AND r.name NOT LIKE '%-hover'
                  AND r.name NOT LIKE '%-active' AND rv.palette_id IS NOT NULL
                """.trimIndent(),
            ),
            "у базовых цветов ссылка на палитру",
        )
        assertEquals(
            "orange/800",
            scalar(
                """
                SELECT p.shade || '/' || p.saturation FROM token_values v
                JOIN token_revisions r ON r.token_id = v.token_id
                JOIN token_value_revisions rv ON rv.token_value_id = v.id
                JOIN palette p ON p.id = rv.palette_id
                WHERE v.tenant_id = '$tenant' AND r.name = 'syntax.default.orange'
                  AND v.platform = 'web' AND v.mode = 'light'
                ORDER BY rv.version_sequence_number DESC LIMIT 1
                """.trimIndent(),
            ),
        )
        assertEquals(
            "[\"#B14B10FF\"]",
            themeValue(tenant, "syntax.default.orange-hover", "web", "light").replace(" ", ""),
        )
    }

    /** Значения `syntax.*` темы: имя, платформа, режим, строка палитры и JSON значения (`<null>` — SQL NULL). */
    private fun syntaxThemeValues(tenant: String): String = scalar(
        """
        SELECT string_agg(line, ';' ORDER BY line) FROM (
            SELECT r.name || '|' || v.platform || '|' || COALESCE(v.mode::text, '') || '|' ||
                   COALESCE(p.type || '/' || p.shade || '/' || p.saturation, '') || '|' ||
                   COALESCE(rv.value::text, '<null>') AS line
            FROM token_values v
            JOIN LATERAL (SELECT name FROM token_revisions WHERE token_id = v.token_id
                          ORDER BY version_sequence_number DESC LIMIT 1) r ON true
            JOIN LATERAL (SELECT * FROM token_value_revisions WHERE token_value_id = v.id
                          ORDER BY version_sequence_number DESC LIMIT 1) rv ON NOT rv.deleted
            LEFT JOIN palette p ON p.id = rv.palette_id
            WHERE v.tenant_id = '$tenant' AND r.name LIKE 'syntax.%'
        ) lines
        """.trimIndent(),
    )

    private fun syntaxValueCount(tenant: String): String = scalar(
        "SELECT count(*) FROM token_values v JOIN token_revisions r ON r.token_id = v.token_id " +
            "WHERE v.tenant_id = '$tenant' AND r.name LIKE 'syntax.%' AND NOT r.deleted",
    )

    private fun themeValue(tenant: String, token: String, platform: String, mode: String): String = scalar(
        """
        SELECT rv.value FROM token_values v
        JOIN token_revisions r ON r.token_id = v.token_id
        JOIN token_value_revisions rv ON rv.token_value_id = v.id
        WHERE v.tenant_id = '$tenant' AND r.name = '$token' AND v.platform = '$platform' AND v.mode = '$mode'
        ORDER BY rv.version_sequence_number DESC LIMIT 1
        """.trimIndent(),
    )

    /** Значения свойств `syntax*` CodeArea, которые в последней редакции ссылаются на токен. */
    private fun codeAreaReferences(system: String): String = scalar(
        """
        SELECT count(*) FROM (
            SELECT DISTINCT ON (r.variation_property_value_id) r.token_id
            FROM variation_property_value_revisions r
            JOIN variation_property_values v ON v.id = r.variation_property_value_id
            JOIN properties p ON p.id = v.property_id
            WHERE v.design_system_id = '$system' AND p.name LIKE 'syntax%'
            ORDER BY r.variation_property_value_id, r.version_sequence_number DESC, r.updated_at DESC
        ) latest WHERE token_id IS NOT NULL
        """.trimIndent(),
    )

    private fun withService(body: suspend SyntaxTokensMigrationPostgresIntegrationTest.() -> Unit) {
        IsolatedPostgresDatabase.create().use { postgres ->
            database = postgres
            runTestWithRealTime(timeout = 300.seconds) {
                runTestApplication {
                    application { partialCatalogModule(configuration(postgres)) }
                    this@SyntaxTokensMigrationPostgresIntegrationTest.client = client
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

    private suspend fun createTheme(system: String, name: String = "first"): String {
        val theme = api("POST", "/api/design-systems/$system/tenants", """{"name":"$name"}""")
        assertEquals(HttpStatusCode.Created, theme.status, theme.bodyAsText())
        return Json.parseToJsonElement(theme.bodyAsText()).jsonObject.getValue("id").jsonPrimitive.content
    }

    private suspend fun addCodeArea(system: String, ids: Map<String, UUID>) {
        val added = api(
            "POST",
            "/api/design-systems/$system/design-system-components",
            """{"componentId":"${ids.getValue("CodeArea")}","fromTemplate":true}""",
        )
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())
    }

    private suspend fun api(method: String, path: String, body: String? = null) =
        client.request(path) {
            this.method = HttpMethod.parse(method)
            header("X-Actor-Type", "user")
            header("X-User-Id", "syntax-owner")
            header("X-Project-Id", "syntax-project")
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

    /** [withoutTriggers] моделирует данные до изменения: триггеры версий не дают переписать прошлое. */
    private fun execute(sql: String, withoutTriggers: Boolean = false) {
        DriverManager.getConnection(database.jdbcUrl, database.username, database.password).use { connection ->
            connection.createStatement().use { statement ->
                if (withoutTriggers) statement.execute("SET session_replication_role = replica")
                statement.execute(sql)
            }
        }
    }
}
