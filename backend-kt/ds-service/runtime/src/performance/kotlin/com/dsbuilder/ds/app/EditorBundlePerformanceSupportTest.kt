package com.dsbuilder.ds.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Проверки измерений выполняются вместе с отдельным сценарием, не входят в обычный test. */
class EditorBundlePerformanceSupportTest {
    @Test
    fun `persisted fingerprints reject stable value changes with identical counts`() {
        val original = Json.parseToJsonElement("""{"export":{"value":12},"properties":[{"id":"a","name":"gap"}]}""")
        val reordered = Json.parseToJsonElement("""{"properties":[{"name":"gap","id":"a"}],"export":{"value":12}}""")
        val changed = Json.parseToJsonElement("""{"export":{"value":13},"properties":[{"id":"a","name":"gap"}]}""")
        val hash = verifyBundleFingerprint(original, null, "baseline")
        val keys = listOf("Divider-draft", "Divider-published", "AiAnswer-draft", "AiAnswer-published")
        val saved = JsonObject(mapOf("fingerprints" to JsonObject(keys.associateWith { JsonPrimitive(hash) })))
        val restored = requireBundleFingerprints(Json.parseToJsonElement(saved.toString()).jsonObject)
        assertEquals(hash, verifyBundleFingerprint(reordered, restored.string("AiAnswer-published"), "restored"))
        assertFailsWith<IllegalStateException> {
            verifyBundleFingerprint(changed, restored.string("AiAnswer-published"), "restored")
        }
        assertFailsWith<IllegalArgumentException> { requireBundleFingerprints(JsonObject(emptyMap())) }
        assertFailsWith<IllegalArgumentException> {
            requireBundleFingerprints(
                JsonObject(mapOf("fingerprints" to JsonObject(mapOf("AiAnswer-draft" to JsonPrimitive(hash))))),
            )
        }
    }

    @Test
    fun `SQL differences retain new groups and isolate users and statement levels`() {
        val first = EditorBundleSqlStatistics.Key(1, 100, true)
        val nested = first.copy(topLevel = false)
        val anotherUser = first.copy(user = 2)
        val entry = EditorBundleSqlStatistics.Entry("SELECT value FROM fixture WHERE id=$1", 7, 35.0, 7, 9, 2)
        val result = EditorBundleSqlStatistics.difference(
            mapOf(first to entry),
            mapOf(
                first to entry.copy(calls = 9, executionMs = 47.0, rows = 9),
                nested to entry.copy(calls = 1, executionMs = 3.0),
                anotherUser to entry.copy(calls = 1, executionMs = 4.0),
            ),
        ).map { it.jsonObject }
        assertEquals(3, result.size)
        assertEquals("2", result.first().string("calls"))
        assertEquals("12.0", result.first().string("totalExecMs"))
        assertEquals("6.0", result.first().string("meanExecMs"))
        assertEquals(0, EditorBundleSqlStatistics.difference(mapOf(first to entry), mapOf(first to entry)).size)
        assertFailsWith<IllegalStateException> {
            EditorBundleSqlStatistics.difference(mapOf(first to entry), mapOf(first to entry.copy(calls = 1)))
        }
    }

    @Test
    fun `events from neighboring requests never replace missing measurements`() {
        EditorBundleRequestEvents().use { events ->
            events.begin("selected")
            val logger = LoggerFactory.getLogger("editor-performance-test")
            logger.info("""{"event":"http_request","correlationId":"other","durationMs":999}""")
            assertFailsWith<IllegalStateException> { events.event("http_request") }
            logger.info("""{"event":"http_request","correlationId":"selected","durationMs":17}""")
            assertEquals("17", events.event("http_request").string("durationMs"))
            events.begin("next")
            assertFailsWith<IllegalStateException> { events.event("http_request") }
        }
    }
}
