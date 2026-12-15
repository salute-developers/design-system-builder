package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.data.BatchJdbc
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import kotlin.system.measureNanoTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Отдельный замер точных счётчиков и диапазонных страниц; не входит в обычные проверки. */
class JournalActionsPerformanceTest {
    @Test
    fun measureTenAndHundredThousandActions() {
        val report = journalReport("dsb-journal-actions-performance.txt")
        report.writeText("")
        val slow = mutableListOf<String>()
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
                    // Редактор открывает ДС до журнала: startup Ktor и пула не является временем запроса журнала.
                    api.get("/api/design-systems/${fixture.owner}")
                    suspend fun measure(name: String, path: String) {
                        val samples = List(25) {
                            measureNanoTime {
                                val response = api.get(path)
                                if (name == "deep") {
                                    assertEquals(10, response.jsonObject.getValue("items").jsonArray.size)
                                }
                            } / 1_000_000.0
                        }.sorted()
                        val p95 = samples[23]
                        report.appendText("$size $name median=${samples[12]} p95=$p95 ms (25 samples)\n")
                        if (name != "deep" && p95 > 500) slow += "$size $name p95=$p95 ms"
                    }
                    measure("first-with-summary", "$root/actions?limit=10")
                    measure("summary", "$root/summary")
                    measure("themes-with-summary", "$root/actions?limit=10&source=themes")
                    measure("empty-colors-with-summary", "$root/actions?limit=10&source=colors")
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
        assertTrue(slow.isEmpty(), "Journal p95 must be <=500ms: $slow")
    }

    @Test
    fun measureChangedTokenIds() {
        val report = journalReport("dsb-journal-token-ids-performance.txt")
        report.writeText("")
        val slow = mutableListOf<String>()
        for (size in listOf(10_000, 100_000)) {
            IsolatedPostgresDatabase.create().use { postgres ->
                val db = Database.connect(postgres.jdbcUrl, user = postgres.username, password = postgres.password)
                val seededAt = System.nanoTime()
                val fixture = transaction(db = db) {
                    val f = JournalProjectionSqlFixture(size, baselineValues = true)
                    BatchJdbc().query(
                        "INSERT INTO token_value_revisions(token_value_id,design_system_id,design_system_version_id," +
                            "version_sequence_number,value) SELECT id,design_system_id,?::uuid,1,'[2]'::jsonb " +
                            "FROM token_values WHERE design_system_id=?",
                        f.draft,
                        f.owner,
                    )
                    f.seedUnchanged(size)
                    BatchJdbc().query("ANALYZE")
                    f
                }
                report.appendText("$size fixture=${(System.nanoTime() - seededAt) / 1_000_000} ms\n")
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
                    api.get("/api/design-systems/${fixture.owner}")
                    for ((label, tenant, count) in listOf(
                        Triple("changed", fixture.existingTenant, size),
                        Triple("creation-baseline", fixture.newTenant, 0),
                    )) {
                        val samples = List(25) {
                            measureNanoTime {
                                val response = api.get(
                                    "/api/design-systems/${fixture.owner}/changes/token-ids" +
                                        "?tenantId=$tenant",
                                )
                                assertEquals(count, response.jsonObject.getValue("tokenIds").jsonArray.size)
                            } / 1_000_000.0
                        }.sorted()
                        report.appendText(
                            "$size $label token-ids HTTP median=${samples[12]} p95=${samples[23]} ms (25 samples)\n",
                        )
                        if (samples[23] > 500) slow += "$size $label p95=${samples[23]} ms"
                    }
                }
                transaction(db = db) {
                    BatchJdbc().query(
                        "SELECT set_config('work_mem','16MB',true), " +
                            "set_config('plan_cache_mode','force_custom_plan',true)",
                    )
                    val query = requireNotNull(javaClass.getResource("/dsbuilder/ds/seeds/journal-token-ids.sql"))
                        .readText()
                    val plan = BatchJdbc().read(
                        "EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) $query",
                        fixture.owner,
                        fixture.draft,
                        1L,
                        0L,
                        fixture.existingTenant,
                    ) { it.getString(1) }.single()
                    journalReport("dsb-journal-$size-token-ids.json").writeText(plan)
                }
            }
        }
        assertTrue(slow.isEmpty(), "token-ids p95 must be <=500ms: $slow")
    }

    private fun capturePlans(fixture: JournalProjectionSqlFixture, size: Int, cursor: String) {
        val jdbc = BatchJdbc()
        fun save(label: String, query: String, args: List<Any?>) {
            val result = jdbc.readArguments("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) $query", args) {
                it.getString(1)
            }.single()
            journalReport("dsb-journal-$size-$label.json").writeText(result)
        }
        val fields = kotlinx.serialization.json.Json.parseToJsonElement(
            String(java.util.Base64.getUrlDecoder().decode(cursor), Charsets.UTF_8),
        ).jsonArray.map { it.jsonPrimitive.content }
        val time = java.sql.Timestamp.from(java.time.Instant.parse(fields[3]))
        val standalone = fields[4].startsWith("s_")
        val key = if (standalone) fields[4].split('_', limit = 4).take(3).joinToString("_") + "_" else fields[4]
        val comparison = if (standalone) "<=" else "<"
        val candidates = requireNotNull(
            javaClass.getResource("/dsbuilder/ds/journal/action-candidates.sql"),
        ).readText()
        for (deep in listOf(false, true)) {
            val groupPosition = if (deep) "AND (changed_at, journal_action_key) $comparison (?, ?)" else ""
            val singlePosition = if (deep) "AND (updated_at, journal_subject_key) $comparison (?, ?)" else ""
            val position = if (deep) listOf(time, key) else emptyList()
            // source=null: same production template, no token joins and predicate=true.
            save(
                if (deep) "list-deep" else "list-first",
                candidates.replace("@groupPosition@", groupPosition)
                    .replace("@singlePosition@", singlePosition)
                    .replace("@join@", "")
                    .replace("@predicate@", "true")
                    .replace("@limit@", "11"),
                listOf(fixture.draft) + position + listOf(fixture.draft) + position,
            )
        }
        val summary = requireNotNull(javaClass.getResource("/dsbuilder/ds/seeds/journal-summary.sql")).readText()
        val memory = jdbc.read("SHOW work_mem") { it.getString(1) }.single()
        jdbc.query("SELECT set_config('work_mem','16MB',true), set_config('plan_cache_mode','force_custom_plan',true)")
        try {
            save("summary-folded", summary, listOf(fixture.owner, fixture.draft, 1L, 0L))
        } finally {
            jdbc.query("SELECT set_config('work_mem',?,true)", memory)
        }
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
