package com.dsbuilder.ds.app

import com.dsbuilder.ds.designsystems.application.CreationProjectRole
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import org.koin.dsl.module
import java.io.File
import java.sql.DriverManager
import java.util.UUID
import kotlin.system.measureNanoTime

/** Сценарий queryPerformance для Divider и полного AiAnswer на PostgreSQL. */
internal fun measureEditorBundles() = runBlocking {
    withTimeout(900_000) {
        IsolatedPostgresDatabase.create().use { postgres ->
            val imported = System.getProperty("ds.performance.fixtureImport").orEmpty()
            if (imported.isNotEmpty()) postgres.importFixture(imported, false)
            val configuration = DsServiceConfiguration(
                0, editorBundleDatabaseUrl(postgres.jdbcUrl), postgres.username, postgres.password,
                4, 5_000, null, true, false, null,
            )
            val overrides = listOf(
                module {
                    single<CreationProjectRole> { CreationProjectRole { _, _, _, _ -> "owner" } }
                },
            )
            withPerformanceApplication(configuration, overrides) { client ->
                val api = EditorBundlePerformanceFixture(client)
                val metadata = if (imported.isEmpty()) {
                    api.seed()
                } else {
                    Json.parseToJsonElement(File("$imported.json").readText()).jsonObject
                }
                DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { sql ->
                    sql.createStatement().use { it.execute("ANALYZE") }
                }
                check(metadata.string("scenario") == "editor-bundle-v1") { "Несовместимый снимок сценария" }
                val baseline = if (imported.isEmpty()) null else requireBundleFingerprints(metadata)
                val fingerprints = linkedMapOf<String, JsonElement>()
                DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { sql ->
                    val statistics = EditorBundleSqlStatistics(sql)
                    val series = linkedMapOf<String, JsonElement>()
                    EditorBundleRequestEvents().use { events ->
                        for (name in listOf("Divider", "AiAnswer")) {
                            for (boundary in listOf("draft", "published")) {
                                val component = metadata.getValue("components").string(name)
                                val version = if (boundary == "draft") {
                                    ""
                                } else {
                                    "&versionId=${metadata.string("version")}"
                                }
                                val path = "/api/design-systems/${metadata.string("system")}/components/" +
                                    "$component/editor-bundle?platform=compose$version"
                                val key = "$name-$boundary"
                                val measured = measureBundleSeries(
                                    api,
                                    events,
                                    statistics,
                                    path,
                                    name,
                                    baseline?.string(key),
                                )
                                fingerprints[key] = measured.getValue("sha256")
                                val expectedSizes = metadata.getValue("sizes").jsonObject.getValue(name)
                                check(measured.getValue("sizes") == expectedSizes) {
                                    "Размеры $name не совпали с метаданными снимка"
                                }
                                series["$name-$boundary"] = measured
                            }
                        }
                    }
                    val verifiedMetadata = JsonObject(metadata + ("fingerprints" to JsonObject(fingerprints)))
                    val export = System.getProperty("ds.performance.fixtureExport").orEmpty()
                    if (export.isNotEmpty()) {
                        postgres.exportFixture(export)
                        File("$export.json").writeText(verifiedMetadata.toString())
                    }
                    val output = File(requireNotNull(System.getProperty("ds.performance.output")))
                    output.absoluteFile.parentFile.mkdirs()
                    output.writeText(
                        editorPerformanceJson.encodeToString(
                            JsonObject.serializer(),
                            editorPerformanceReport(verifiedMetadata, series),
                        ),
                    )
                }
            }
        }
    }
}

private suspend fun measureBundleSeries(
    api: EditorBundlePerformanceFixture,
    events: EditorBundleRequestEvents,
    statistics: EditorBundleSqlStatistics,
    path: String,
    name: String,
    baseline: String?,
): JsonObject {
    val expected = canonicalBundle(api.json("GET", path))
    val fingerprint = verifyBundleFingerprint(expected, baseline, path)
    val sizes = editorBundleSizes(expected.jsonObject, name)
    repeat(5) { check(canonicalBundle(api.json("GET", path)) == expected) }
    val before = statistics.snapshot()
    val samples = List(20) {
        val correlation = UUID.randomUUID().toString()
        events.begin(correlation)
        var bytes = 0
        val clientMs = measureNanoTime {
            val response = api.request("GET", path, correlation = correlation)
            val text = response.bodyAsText()
            check(response.status.value == 200) { text }
            check(response.headers["X-Correlation-Id"] == correlation)
            bytes = text.toByteArray().size
            check(canonicalBundle(Json.parseToJsonElement(text)) == expected) { "Ответ изменился: $path" }
        } / 1_000_000.0
        val http = events.await("http_request")
        val transaction = events.await("ds_transaction")
        buildJsonObject {
            put("correlationId", JsonPrimitive(correlation))
            put("clientMs", JsonPrimitive(clientMs))
            put("responseBytes", JsonPrimitive(bytes))
            put("serverMs", http.getValue("durationMs"))
            put("transaction", transaction)
        }
    }
    val queries = EditorBundleSqlStatistics.difference(before, statistics.snapshot())
    check(queries.isNotEmpty()) { "Не получена статистика SQL" }
    val times = samples.map { it.string("clientMs").toDouble() }.sorted()
    return buildJsonObject {
        put("sha256", JsonPrimitive(fingerprint))
        put("sizes", sizes)
        put("medianMs", JsonPrimitive((times[9] + times[10]) / 2))
        put("p95Ms", JsonPrimitive(times[18]))
        put("samples", JsonArray(samples))
        put("queries", queries)
    }
}

private val editorPerformanceJson = Json { prettyPrint = true }

private fun editorPerformanceReport(
    metadata: JsonObject,
    series: Map<String, JsonElement>,
): JsonObject = buildJsonObject {
    put("scenario", JsonPrimitive("editor-bundle"))
    put("fixture", metadata)
    put("warmup", JsonPrimitive(5))
    put("repeats", JsonPrimitive(20))
    put("explain", JsonPrimitive(System.getenv("DS_EDITOR_BUNDLE_EXPLAIN") == "true"))
    put("queryDiagnostics", JsonPrimitive(System.getenv("DS_QUERY_DIAGNOSTICS")))
    put("netty", JsonPrimitive(System.getProperty("ds.performance.netty")))
    put("sqlScope", JsonPrimitive("series window; may include background application queries"))
    put("series", JsonObject(series))
}

/** Только для отдельного прохода планов на собственной БД: не использовать его времена как исходную серию. */
private fun editorBundleDatabaseUrl(jdbcUrl: String): String {
    if (System.getenv("DS_EDITOR_BUNDLE_EXPLAIN") != "true") return jdbcUrl
    val options = listOf(
        "session_preload_libraries=auto_explain",
        "auto_explain.log_min_duration=5",
        "auto_explain.log_analyze=on",
        "auto_explain.log_buffers=on",
        "auto_explain.log_timing=off",
        "auto_explain.log_format=json",
        "auto_explain.log_parameter_max_length=0",
        "application_name=editor-bundle-explain",
    ).joinToString(" ") { "-c $it" }
    val separator = if ('?' in jdbcUrl) "&" else "?"
    val encoded = java.net.URLEncoder.encode(options, java.nio.charset.StandardCharsets.UTF_8)
    return jdbcUrl + separator + "options=" + encoded
}
