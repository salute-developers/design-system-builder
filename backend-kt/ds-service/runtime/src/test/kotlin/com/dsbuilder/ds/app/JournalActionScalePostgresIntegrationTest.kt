package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.data.BatchJdbc
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.io.File
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Большие порции, глубокий курсор состава и атомарность внутренних порций на PostgreSQL. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalActionScalePostgresIntegrationTest {
    @Test
    fun `a hundred thousand group members are read once with a constant fingerprint`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            val db = Database.connect(postgres.jdbcUrl, user = postgres.username, password = postgres.password)
            val group = UUID.randomUUID()
            val fixture = transaction(db = db) { seedValues(100_000, group) }
            transaction(db = db) { groupPlans(fixture, group) }
            integrationTestApplication {
                application { partialCatalogModule(configuration(postgres)) }
                val api = JournalHttpFixture(client, "project")
                val root = "/api/design-systems/${fixture.owner}/changes"
                val page = api.get("$root/actions?limit=10").jsonObject
                assertEquals(2, page.getValue("summary").jsonObject.getValue("total").jsonPrimitive.content.toInt())
                val snapshot = page.getValue("snapshot").jsonPrimitive.content
                val seen = hashSetOf<String>()
                var cursor: String? = null
                var fingerprint: String? = null
                var pages = 0
                val started = System.nanoTime()
                do {
                    val continuation = cursor?.let { "&cursor=$it" }.orEmpty()
                    val details = api.get("$root/actions/g_$group?snapshot=$snapshot&limit=50$continuation").jsonObject
                    val members = details.getValue("items").jsonArray
                    assertEquals(50, members.size)
                    members.forEach { assertTrue(seen.add(it.jsonObject.getValue("entityId").jsonPrimitive.content)) }
                    val actual = details.getValue("fingerprint").jsonPrimitive.content
                    if (fingerprint == null) fingerprint = actual else assertEquals(fingerprint, actual)
                    cursor = details["nextCursor"]?.takeUnless { it.toString() == "null" }?.jsonPrimitive?.content
                    pages++
                } while (cursor != null)
                assertEquals(100_000, seen.size)
                assertEquals(2_000, pages)
                record("group-100000-pages", (System.nanoTime() - started) / 1_000_000.0)
            }
        }
    }

    @Test
    fun `a group larger than the address limit reverts atomically and replay preserves later writes`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            val db = Database.connect(postgres.jdbcUrl, user = postgres.username, password = postgres.password)
            val group = UUID.randomUUID()
            val fixture = transaction(db = db) { seedValues(401, group) }
            integrationTestApplication {
                application { partialCatalogModule(configuration(postgres)) }
                val api = JournalHttpFixture(client, "project")
                val root = "/api/design-systems/${fixture.owner}"
                val page = api.get("$root/changes/actions").jsonObject
                val snapshot = page.getValue("snapshot").jsonPrimitive.content
                val detail = api.get("$root/changes/actions/g_$group?snapshot=$snapshot&limit=1").jsonObject
                val body = JsonObject(
                    mapOf(
                        "draftId" to JsonPrimitive(fixture.draft.toString()),
                        "fingerprint" to detail.getValue("fingerprint"),
                    ),
                ).toString()
                val key = UUID.randomUUID().toString()
                val started = System.nanoTime()
                val result = api.request("POST", "$root/changes/actions/g_$group/revert", body, idempotencyKey = key)
                assertEquals(HttpStatusCode.OK, result.status, result.bodyAsText())
                record("group-revert-401", (System.nanoTime() - started) / 1_000_000.0)
                val remaining = api.get("$root/changes/actions").jsonObject.getValue("items").jsonArray
                assertTrue(remaining.none { it.jsonObject.getValue("actionId").jsonPrimitive.content == "g_$group" })
                val value = transaction(db = db) { failureId(fixture) }
                api.call("PATCH", "$root/token-values/$value", """{"value":[3]}""")
                val later = api.get("$root/changes/actions")
                val replay = api.request("POST", "$root/changes/actions/g_$group/revert", body, idempotencyKey = key)
                assertEquals(HttpStatusCode.OK, replay.status, replay.bodyAsText())
                assertEquals(later, api.get("$root/changes/actions"))
            }
        }
    }

    @Test
    fun `large atomic revert rolls back intermediate portions and replay cannot erase a later edit`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            val db = Database.connect(postgres.jdbcUrl, user = postgres.username, password = postgres.password)
            val group = UUID.randomUUID()
            val fixture = transaction(db = db) { seedValues(10_001, group) }
            integrationTestApplication {
                application { partialCatalogModule(configuration(postgres)) }
                val api = JournalHttpFixture(client, "project")
                val root = "/api/design-systems/${fixture.owner}"
                val page = api.get("$root/changes/actions?limit=10").jsonObject
                val snapshot = page.getValue("snapshot").jsonPrimitive.content
                val details = api.get("$root/changes/actions/g_$group?snapshot=$snapshot&limit=1").jsonObject
                val body = JsonObject(
                    mapOf(
                        "draftId" to JsonPrimitive(fixture.draft.toString()),
                        "fingerprint" to details.getValue("fingerprint"),
                    ),
                ).toString()
                val reset = JsonObject(
                    mapOf(
                        "draftId" to JsonPrimitive(fixture.draft.toString()),
                        "draftRevision" to page.getValue("context").jsonObject.getValue("draftRevision"),
                    ),
                ).toString()
                transaction(db = db) {
                    TransactionManager.current().exec(
                        """
                        CREATE FUNCTION fail_journal_revert() RETURNS trigger LANGUAGE plpgsql AS $$
                        BEGIN RAISE EXCEPTION 'injected' USING ERRCODE='23514'; END; $$;
                        CREATE TRIGGER injected_revert_failure BEFORE DELETE ON token_value_revisions
                        FOR EACH ROW WHEN (OLD.token_value_id=(SELECT NULL::uuid))
                        EXECUTE FUNCTION fail_journal_revert();
                        """.trimIndent().replace("(SELECT NULL::uuid)", "'${failureId(fixture)}'::uuid"),
                    )
                }
                assertEquals(
                    HttpStatusCode.Conflict,
                    api.request("POST", "$root/changes/actions/g_$group/revert", body).status,
                )
                val failedReset = api.request("POST", "$root/changes/revert-draft", reset)
                assertEquals(HttpStatusCode.Conflict, failedReset.status, failedReset.bodyAsText())
                val afterFailure = api.get("$root/changes/actions").jsonObject
                assertEquals(page.getValue("snapshot"), afterFailure.getValue("snapshot"))
                transaction(db = db) {
                    TransactionManager.current().exec("DROP TRIGGER injected_revert_failure ON token_value_revisions")
                    TransactionManager.current().exec("DROP FUNCTION fail_journal_revert()")
                }
                val key = UUID.randomUUID().toString()
                val started = System.nanoTime()
                val response = api.request("POST", "$root/changes/revert-draft", reset, idempotencyKey = key)
                assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
                record("reset-10001", (System.nanoTime() - started) / 1_000_000.0)
                assertEquals(JsonArray(emptyList()), api.get("$root/changes/actions").jsonObject.getValue("items"))
                val published = transaction(db = db) {
                    BatchJdbc().read(
                        """
                        SELECT count(*),bool_and(revision.value='[1]'::jsonb)
                        FROM token_value_revisions revision JOIN design_system_versions boundary
                          ON boundary.id=revision.design_system_version_id
                        WHERE revision.design_system_id=? AND boundary.status IN ('baseline','published')
                        """.trimIndent(),
                        fixture.owner,
                    ) { it.getInt(1) to it.getBoolean(2) }.single()
                }
                assertEquals(10_001 to true, published)
                val value = transaction(db = db) { failureId(fixture) }
                api.call("PATCH", "$root/token-values/$value", """{"value":[3]}""")
                val later = api.get("$root/changes/actions").jsonObject
                val replay = api.request("POST", "$root/changes/revert-draft", reset, idempotencyKey = key)
                assertEquals(HttpStatusCode.OK, replay.status, replay.bodyAsText())
                assertEquals(later, api.get("$root/changes/actions").jsonObject)
                val stale = api.request("POST", "$root/changes/revert-draft", reset)
                assertEquals(HttpStatusCode.Conflict, stale.status)
            }
        }
    }

    private fun seedValues(size: Int, group: UUID): JournalProjectionSqlFixture {
        val fixture = JournalProjectionSqlFixture(size, baselineValues = true)
        val jdbc = BatchJdbc()
        jdbc.query("SELECT set_config('ds.journal_action_id', ?, true)", group.toString())
        jdbc.query(
            """
            INSERT INTO token_value_revisions(token_value_id,design_system_id,design_system_version_id,
                version_sequence_number,value)
            SELECT id,design_system_id,?::uuid,1,'[2]'::jsonb FROM token_values WHERE design_system_id=?
            """.trimIndent(),
            fixture.draft,
            fixture.owner,
        )
        jdbc.query("SELECT set_config('ds.journal_action_id', '', true)")
        jdbc.query("ANALYZE")
        return fixture
    }

    private fun failureId(fixture: JournalProjectionSqlFixture): UUID = BatchJdbc().read(
        "SELECT id FROM token_values WHERE design_system_id=? ORDER BY id DESC LIMIT 1",
        fixture.owner,
    ) { it.getObject(1, UUID::class.java) }.single()

    private fun groupPlans(fixture: JournalProjectionSqlFixture, group: UUID) {
        val sql = requireNotNull(javaClass.getResource("/dsbuilder/ds/seeds/journal-group-candidates.sql")).readText()
        val after = BatchJdbc().read(
            "SELECT id FROM token_values WHERE design_system_id=? ORDER BY id OFFSET 99000 LIMIT 1",
            fixture.owner,
        ) { it.getObject(1, UUID::class.java) }.single()
        for ((label, position) in listOf("first" to null, "deep" to after)) {
            val plan = BatchJdbc().read(
                "EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) $sql",
                fixture.owner, fixture.draft, 1L, 0L, null, position, group, null, 51,
            ) { it.getString(1) }.single()
            File("/private/tmp/dsb-journal-group-$label.json").writeText(plan)
        }
    }

    private fun record(label: String, milliseconds: Double) {
        File("/private/tmp/dsb-journal-scale-metrics.txt").appendText("$label: $milliseconds ms\n")
    }

    private fun configuration(postgres: IsolatedPostgresDatabase) = DsServiceConfiguration(
        0, postgres.jdbcUrl, postgres.username, postgres.password, 4, 5_000, null, false, false, null,
    )
}
