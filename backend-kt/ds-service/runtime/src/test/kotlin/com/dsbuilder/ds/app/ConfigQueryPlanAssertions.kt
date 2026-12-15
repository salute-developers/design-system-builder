package com.dsbuilder.ds.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.sql.DriverManager
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Проверяет реальный SQL обработчика на большом каталоге без зависимости от скорости машины. */
internal fun assertConfigCatalogPlan(db: IsolatedPostgresDatabase, ds: String, version: String?, sql: String) {
    DriverManager.getConnection(db.jdbcUrl, db.username, db.password).use { connection ->
        connection.autoCommit = false
        try {
            connection.createStatement().use { statement ->
                statement.execute("SET TRANSACTION READ ONLY")
                statement.execute("SET LOCAL statement_timeout='15s'")
                // Гарантия CTE должна сохраняться без необязательной материализации оптимизатора.
                statement.execute("SET LOCAL enable_material=off")
                statement.execute("SET LOCAL enable_hashjoin=off")
                statement.execute("SET LOCAL enable_mergejoin=off")
                statement.execute(
                    "SELECT set_config('ds.design_system_id','$ds',true), " +
                        "set_config('ds.project_id','project-a',true),set_config('ds.system_admin','false',true)," +
                        "set_config('ds.version_id','${version.orEmpty()}',true)",
                )
                statement.executeQuery("EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, FORMAT JSON) $sql").use { rows ->
                    check(rows.next())
                    val plan = Json.parseToJsonElement(rows.getString(1)).jsonArray.single()
                        .jsonObject.getValue("Plan").jsonObject
                    assertEquals("55", plan.getValue("Actual Rows").jsonPrimitive.content)
                    val catalog = planNodes(plan).single {
                        it["Subplan Name"]?.jsonPrimitive?.content == "CTE config_properties"
                    }
                    assertEquals("1", catalog.getValue("Actual Rows").jsonPrimitive.content, catalog.toString())
                    val scans = planNodes(plan).filter {
                        it["Relation Name"]?.jsonPrimitive?.content == "core_release_properties"
                    }
                    assertTrue(scans.isNotEmpty(), "expected a Core catalog scan")
                    assertTrue(
                        scans.all { it.getValue("Actual Loops").jsonPrimitive.content == "1" },
                        scans.toString(),
                    )
                }
            }
        } finally {
            connection.rollback()
        }
    }
}

private fun planNodes(plan: JsonObject): List<JsonObject> = listOf(plan) +
    plan["Plans"]?.jsonArray.orEmpty().flatMap { planNodes(it.jsonObject) }
