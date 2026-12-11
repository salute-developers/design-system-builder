package com.dsbuilder.ds.designsystems.domain

import com.dsbuilder.ds.core.domain.JournalValueField
import com.dsbuilder.ds.core.domain.JournalValuePresentation
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID

/** Собирает компактные действия из порций видимых отличий, освобождая их предметные значения. */
internal class JournalActionCollector {
    private val actions = linkedMapOf<String, JournalAction>()

    fun add(
        change: DraftChange,
        group: UUID?,
        tokenTypes: Map<UUID, String?>,
        presentation: JournalValuePresentation? = null,
    ) {
        val source = source(change, tokenTypes)
        if (group == null) {
            val fields = if (presentation == null) {
                draftChangeDisplayPaths(change, tokenTypes)?.map { JournalValueField(it, "", null, null, setOf(it)) }
            } else {
                presentation.fields
            }
            for (field in fields ?: listOf(null)) {
                val path = field?.id
                val id = JournalSubjectAddress(change.entityType, change.entityId, path).actionId()
                actions[id] = action(id, change, path, source, grouped = false).copy(
                    revertPaths = field?.revertPaths,
                    parameterLabel = field?.label?.takeIf(String::isNotEmpty),
                )
            }
        } else {
            val id = "g_$group"
            val previous = actions[id]
            val next = action(id, change, null, source, grouped = true)
            actions[id] = if (previous == null) {
                next
            } else {
                val latest = listOf(previous, next).minWith(
                    compareBy<JournalAction> {
                        if (it.entityType == "token" && it.operation != ChangeOperation.UPDATED) 0 else 1
                    }.thenByDescending { it.changedAt }
                        .thenBy { it.entityType }.thenBy { it.entityId.toString() },
                )
                latest.copy(
                    sources = previous.sources + source,
                    changedAt = maxOf(previous.changedAt, next.changedAt),
                )
            }
        }
    }

    fun result(): List<JournalAction> = legacyJournalStructurePairs(actions.values).sortedWith(
        compareByDescending<JournalAction> { it.changedAt }.thenByDescending { it.actionId },
    )

    private fun action(
        id: String,
        change: DraftChange,
        path: String?,
        source: String,
        grouped: Boolean,
    ) = JournalAction(
        id, grouped, change.entityType, change.entityId, path, setOf(source), change.actorId, change.changedAt,
        change.operation,
        JsonObject(
            (change.currentValue ?: change.previousValue).orEmpty().filterKeys {
                it.endsWith("_id") ||
                    it in SUBJECT_FIELDS
            },
        ),
    )

    private fun source(change: DraftChange, tokenTypes: Map<UUID, String?>): String {
        val value = change.currentValue ?: change.previousValue
        val id = when (change.entityType) {
            "token" -> change.entityId
            "token-value" -> value?.get("token_id")?.jsonPrimitive?.content?.let(UUID::fromString)
            else -> null
        }
        return journalSource(change.entityType, tokenTypes[id])
    }

    private companion object {
        val SUBJECT_FIELDS = setOf(
            "mode", "platform", "name", "display_name", "label", "kind", "type", "shade", "code", "system_key",
            "group_label", "slot_type", "slot_shade", "step",
        )
    }
}
