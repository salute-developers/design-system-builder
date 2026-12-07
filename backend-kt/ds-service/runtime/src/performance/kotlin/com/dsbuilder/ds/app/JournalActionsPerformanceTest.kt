package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.data.BatchJdbc
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.io.File
import kotlin.system.measureNanoTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Отдельный замер точных счётчиков и диапазонных страниц; не входит в обычные проверки. */
class JournalActionsPerformanceTest {
    @Test
    fun measureTenAndHundredThousandActions() {
        val report = File("/private/tmp/dsb-journal-actions-performance.txt")
        report.writeText("")
        for (size in listOf(10_000, 100_000)) {
            IsolatedPostgresDatabase.create().use { postgres ->
                val db = Database.connect(postgres.jdbcUrl, user = postgres.username, password = postgres.password)
                val fixture = transaction(db = db) {
                    val f = JournalProjectionSqlFixture(size, baselineValues = true)
                    BatchJdbc().query(
                        """
                        INSERT INTO token_value_revisions(token_value_id,design_system_id,design_system_version_id,
                            version_sequence_number,value)
                        SELECT id,design_system_id,?::uuid,1,'[2]'::jsonb FROM token_values WHERE design_system_id=?
                        """.trimIndent(),
                        f.draft,
                        f.owner,
                    )
                    BatchJdbc().query("ANALYZE")
                    f
                }
                integrationTestApplication {
                    application {
                        module(
                            DsServiceConfiguration(
                                0, postgres.jdbcUrl, postgres.username, postgres.password, 4, 5_000,
                                null, false, false, null,
                            ),
                        )
                    }
                    val api = JournalHttpFixture(client, "project")
                    val root = "/api/design-systems/${fixture.owner}/changes"
                    suspend fun measure(name: String, path: String) {
                        val samples = List(7) {
                            measureNanoTime {
                                val response = api.get(path)
                                if (name == "deep") {
                                    assertEquals(10, response.jsonObject.getValue("items").jsonArray.size)
                                }
                            } / 1_000_000.0
                        }.sorted()
                        report.appendText("$size $name median=${samples[3]} p95=${samples.last()} ms\n")
                    }
                    measure("first-with-summary", "$root/actions?limit=10")
                    measure("summary", "$root/summary")
                    val ids = hashSetOf<String>()
                    val sourceCounts = linkedMapOf<String, Int>()
                    var expectedSources: Map<String, Int> = emptyMap()
                    var cursor: String? = null
                    var deep: String? = null
                    var pages = 0
                    do {
                        val suffix = cursor?.let { "&cursor=$it" }.orEmpty()
                        val page = api.get("$root/actions?limit=200$suffix").jsonObject
                        if (pages == 0) {
                            expectedSources = page.getValue("summary").jsonObject.getValue("sources").jsonObject
                                .mapValues { it.value.jsonPrimitive.content.toInt() }.filterValues { it > 0 }
                            assertEquals(
                                size + 1,
                                page.getValue("summary").jsonObject
                                    .getValue("total").jsonPrimitive.content.toInt(),
                            )
                        } else {
                            assertTrue(page["summary"] == null || page["summary"].toString() == "null")
                        }
                        page.getValue("items").jsonArray.forEach {
                            assertTrue(ids.add(it.jsonObject.getValue("actionId").jsonPrimitive.content))
                            it.jsonObject.getValue("sources").jsonArray.forEach { source ->
                                val key = source.jsonPrimitive.content
                                sourceCounts[key] = (sourceCounts[key] ?: 0) + 1
                            }
                        }
                        if (page.getValue("items").jsonArray.size >= 10) deep = cursor
                        cursor = page["nextCursor"]?.takeUnless { it.toString() == "null" }?.jsonPrimitive?.content
                        pages++
                    } while (cursor != null)
                    assertEquals(size + 1, ids.size)
                    assertEquals(expectedSources, sourceCounts)
                    measure("deep", "$root/actions?limit=10&cursor=${requireNotNull(deep)}")
                    report.appendText(
                        "$size traversal=$pages pages, ${ids.size} unique actions, sources=$sourceCounts\n",
                    )
                    transaction(db = db) { capturePlans(fixture, size, requireNotNull(deep)) }
                }
                measureJournalWrites(db, fixture, size, report)
            }
        }
    }
    private fun capturePlans(fixture: JournalProjectionSqlFixture, size: Int, cursor: String) {
        val jdbc = BatchJdbc()
        fun save(label: String, query: String, args: List<Any?>) {
            val result = jdbc.readArguments("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) $query", args) {
                it.getString(1)
            }.single()
            File("/private/tmp/dsb-journal-$size-$label.json").writeText(result)
        }
        val fields = kotlinx.serialization.json.Json.parseToJsonElement(
            String(java.util.Base64.getUrlDecoder().decode(cursor), Charsets.UTF_8),
        ).jsonArray.map { it.jsonPrimitive.content }
        val time = java.sql.Timestamp.from(java.time.Instant.parse(fields[3]))
        val key = fields[4].split('_', limit = 4).take(3).joinToString("_") + "_"
        val metadata = "SELECT journal_subject_key,updated_at FROM entity_edit_states " +
            "WHERE design_system_version_id=? AND journal_action_id IS NULL AND revision>0 "
        save(
            "metadata-first-range",
            metadata + "ORDER BY updated_at DESC,journal_subject_key DESC LIMIT 11",
            listOf(fixture.draft),
        )
        val comparison = if (fields[4].startsWith("s_")) "<=" else "<"
        save(
            "list-deep",
            """
            WITH grouped AS (
                SELECT journal_action_key AS key, created_at AS changed_at FROM journal_actions actions
                WHERE design_system_version_id=? AND (created_at,journal_action_key) $comparison (?,?)
                  AND EXISTS (SELECT 1 FROM entity_edit_states edits
                    WHERE edits.design_system_version_id=actions.design_system_version_id
                      AND edits.journal_action_id=actions.action_id)
                ORDER BY created_at DESC,journal_action_key DESC LIMIT 11
            ), singles AS (
                SELECT journal_subject_key AS key,updated_at AS changed_at FROM entity_edit_states
                WHERE design_system_version_id=? AND journal_action_id IS NULL AND revision>0
                  AND (updated_at,journal_subject_key) $comparison (?,?)
                ORDER BY updated_at DESC,journal_subject_key DESC LIMIT 11
            )
            SELECT key,changed_at FROM (SELECT * FROM grouped UNION ALL SELECT * FROM singles) candidates
            ORDER BY changed_at DESC,key DESC LIMIT 11
            """.trimIndent(),
            listOf(fixture.draft, time, key, fixture.draft, time, key),
        )
        val summary = requireNotNull(javaClass.getResource("/dsbuilder/ds/seeds/journal-candidates.sql")).readText()
        // Первая страница со сводкой и отдельная сводка выполняют один и тот же обход проекции.
        save("list-first", summary, listOf(fixture.owner, fixture.draft, 1L, 0L, null, null))
        save("summary-candidates", summary, listOf(fixture.owner, fixture.draft, 1L, 0L, null, null))
        val group = java.util.UUID.randomUUID()
        jdbc.query("INSERT INTO journal_actions(design_system_version_id,action_id) VALUES (?,?)", fixture.draft, group)
        jdbc.query(
            "UPDATE entity_edit_states SET journal_action_id=? WHERE design_system_version_id=? " +
                "AND entity_type='token-value'",
            group,
            fixture.draft,
        )
        val details = requireNotNull(
            javaClass.getResource("/dsbuilder/ds/seeds/journal-group-candidates.sql"),
        ).readText()
        val after = jdbc.read(
            "SELECT entity_id FROM entity_edit_states WHERE design_system_version_id=? " +
                "AND entity_type='token-value' ORDER BY entity_id OFFSET ? LIMIT 1",
            fixture.draft,
            size - 100,
        ) { it.getObject(1, java.util.UUID::class.java) }.single()
        for ((label, position) in listOf("first" to null, "deep" to after)) {
            save(
                "details-$label",
                details,
                listOf(fixture.owner, fixture.draft, 1L, 0L, null, position, group, null, 51),
            )
        }
    }
}
