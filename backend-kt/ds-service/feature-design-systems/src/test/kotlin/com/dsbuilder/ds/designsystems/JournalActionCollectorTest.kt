package com.dsbuilder.ds.designsystems

import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.ModelReadQuery
import com.dsbuilder.ds.designsystems.application.JournalActionSnapshot
import com.dsbuilder.ds.designsystems.application.page
import com.dsbuilder.ds.designsystems.domain.ChangeOperation
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import com.dsbuilder.ds.designsystems.domain.DesignSystemVersionId
import com.dsbuilder.ds.designsystems.domain.DraftChange
import com.dsbuilder.ds.designsystems.domain.JournalActionCollector
import com.dsbuilder.ds.designsystems.domain.JournalSubjectAddress
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JournalActionCollectorTest {
    @Test
    fun `documentation excludes other design prefixed entities from its source`() {
        for ((type, source) in mapOf(
            "design-document" to "documentation",
            "design-system" to "components",
            "design-system-component" to "components",
        )) {
            val collector = JournalActionCollector().apply {
                add(value().copy(entityType = type), null, emptyMap())
            }
            assertTrue(collector.result().isNotEmpty())
            assertTrue(collector.result().all { it.sources == setOf(source) }, type)
        }
    }

    @Test
    fun `source confirmation includes mixed batches beyond the first page but excludes unrelated actions`() {
        val collector = JournalActionCollector()
        collector.add(
            value().copy(changedAt = Instant.ofEpochSecond(2)),
            UUID.randomUUID(),
            mapOf(token to "typography"),
        )
        val mixed = UUID.randomUUID()
        collector.add(value(), mixed, mapOf(token to "typography"))
        collector.add(value().copy(entityType = "palette-ramp"), mixed, emptyMap())
        collector.add(value().copy(entityType = "tenant"), UUID.randomUUID(), emptyMap())
        val snapshot = JournalActionSnapshot("snapshot", collector.result())
        val first = (snapshot.page(ModelReadQuery(limit = 1), "typography") as DsResult.Success).value
        assertEquals(1, first.items.size)
        assertEquals(setOf("typography"), first.items.single().sources)
        assertEquals(setOf("typography", "palette"), first.affectedSources)
        val next = (
            snapshot.page(
                ModelReadQuery(limit = 1, cursor = first.nextCursor),
                "typography",
            ) as DsResult.Success
            )
            .value
        assertEquals(null, next.affectedSources)
        assertEquals(setOf("typography", "palette"), next.items.single().sources)
    }

    @Test
    fun `same parameter changes are two standalone rows and one batch row`() {
        val change = value()
        val types = mapOf(token to "typography")
        val standalone = JournalActionCollector().apply { add(change, null, types) }.result()
        assertEquals(setOf("/value/fontSize", "/value/lineHeight"), standalone.map { it.path }.toSet())
        assertTrue(standalone.all { !it.grouped && it.sources == setOf("typography") })
        val group = UUID.randomUUID()
        val batch = JournalActionCollector().apply { add(change, group, types) }.result().single()
        assertEquals("g_$group", batch.actionId)
        assertTrue(batch.grouped)
        assertEquals(null, batch.path)
    }

    @Test
    fun `batch remains one action across portions and contributes to each source once`() {
        val group = UUID.randomUUID()
        val collector = JournalActionCollector()
        collector.add(value(), group, mapOf(token to "typography"))
        collector.add(value().copy(entityType = "palette-ramp"), group, emptyMap())
        collector.add(value().copy(changedAt = Instant.ofEpochSecond(2)), group, mapOf(token to "typography"))
        val action = collector.result().single()
        assertEquals(setOf("typography", "palette"), action.sources)
        assertEquals(Instant.ofEpochSecond(2), action.changedAt)
    }

    @Test
    fun `missing batch metadata preserves standalone presentation and deterministic ordering`() {
        val first = value().copy(entityType = "tenant", changedAt = Instant.ofEpochSecond(3))
        val second = value().copy(entityType = "palette-ramp")
        val collector = JournalActionCollector()
        collector.add(second, null, emptyMap())
        collector.add(first, null, emptyMap())
        val actions = collector.result()
        assertEquals(
            listOf(first.entityId, second.entityId),
            actions.map {
                JournalSubjectAddress.parse(it.actionId)?.entityId
            },
        )
        assertFalse(actions.any { it.grouped })
    }

    @Test
    fun `legacy standalone structure pairs remain one action but batch members never pair across actions`() {
        for ((type, linkType, reference) in listOf(
            Triple("style", "appearance-variation-value", "style_id"),
            Triple("variation", "appearance-variation", "variation_id"),
        )) {
            for (operation in listOf(ChangeOperation.CREATED, ChangeOperation.DELETED)) {
                val entity = value().copy(
                    entityType = type,
                    operation = operation,
                    previousValue = if (operation == ChangeOperation.DELETED) JsonObject(emptyMap()) else null,
                    currentValue = if (operation == ChangeOperation.CREATED) JsonObject(emptyMap()) else null,
                )
                val state = JsonObject(mapOf(reference to JsonPrimitive(entity.entityId.toString())))
                val link = entity.copy(
                    entityId = UUID.randomUUID(),
                    entityType = linkType,
                    previousValue = if (operation == ChangeOperation.DELETED) state else null,
                    currentValue = if (operation == ChangeOperation.CREATED) state else null,
                )
                val collector = JournalActionCollector().apply {
                    add(entity, null, emptyMap())
                    add(link, null, emptyMap())
                }
                assertEquals(link.entityId, collector.result().single().relatedSubject?.entityId)
                val grouped = JournalActionCollector().apply {
                    add(entity, null, emptyMap())
                    add(link, UUID.randomUUID(), emptyMap())
                }
                assertEquals(2, grouped.result().size)
            }
        }
    }

    @Test
    fun `token lifecycle represents derived updates independently of visitation order`() {
        val definition = value().copy(
            entityType = "token",
            entityId = token,
            operation = ChangeOperation.DELETED,
            previousValue = JsonObject(mapOf("type" to JsonPrimitive("gradient"))),
            currentValue = null,
        )
        val derived = value().copy(changedAt = Instant.ofEpochSecond(2))
        for (changes in listOf(listOf(definition, derived), listOf(derived, definition))) {
            val collector = JournalActionCollector()
            val group = UUID.randomUUID()
            changes.forEach { collector.add(it, group, mapOf(token to "gradient")) }
            val action = collector.result().single()
            assertEquals("token", action.entityType)
            assertEquals(ChangeOperation.DELETED, action.operation)
            assertEquals(derived.changedAt, action.changedAt)
        }
    }

    private fun value(): DraftChange = DraftChange(
        UUID.randomUUID(), DesignSystemVersionId(version), DesignSystemId(owner),
        "token-value", UUID.randomUUID(), ChangeOperation.UPDATED, setOf("/value"),
        state("""{"fontSize":16,"lineHeight":20}"""),
        state("""{"fontSize":18,"lineHeight":24}"""),
        "actor", Instant.EPOCH, 1,
    )

    private fun state(value: String) = JsonObject(
        mapOf("token_id" to JsonPrimitive(token.toString()), "value" to Json.parseToJsonElement(value)),
    )

    private val token = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val version = UUID.randomUUID()
}
