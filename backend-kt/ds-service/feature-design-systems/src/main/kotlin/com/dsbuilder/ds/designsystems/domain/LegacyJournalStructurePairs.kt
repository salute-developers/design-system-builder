package com.dsbuilder.ds.designsystems.domain

import kotlinx.serialization.json.jsonPrimitive
import java.time.Duration

/** Сохраняет прежнюю склейку сущности и подключения у записей без ID пакетной команды. */
internal fun legacyJournalStructurePairs(actions: Collection<JournalAction>): Collection<JournalAction> {
    val pairs = mapOf(
        "style" to ("appearance-variation-value" to "style_id"),
        "variation" to ("appearance-variation" to "variation_id"),
    )
    val references = pairs.values.toMap()
    val links = actions.filter { !it.grouped && it.entityType in references }.groupBy {
        LegacyPairKey(
            it.entityType,
            it.operation,
            it.actorId,
            it.subject[references.getValue(it.entityType)]?.jsonPrimitive?.content,
        )
    }
    if (links.isEmpty()) return actions
    val used = hashSetOf<String>()
    val replacements = actions.filter { !it.grouped && it.operation != ChangeOperation.UPDATED }
        .mapNotNull { entity ->
            val rule = pairs[entity.entityType] ?: return@mapNotNull null
            val candidates = links[
                LegacyPairKey(
                    rule.first,
                    entity.operation,
                    entity.actorId,
                    entity.entityId.toString(),
                ),
            ].orEmpty()
            val link = candidates.filterNot { it.actionId in used }.minWithOrNull(
                compareBy<JournalAction> {
                    Duration.between(entity.changedAt, it.changedAt).abs()
                }.thenBy { it.actionId },
            ) ?: return@mapNotNull null
            used.add(link.actionId)
            entity.actionId to entity.copy(
                relatedSubject = JournalRelatedSubject(link.entityType, link.entityId, link.subject),
            )
        }.toMap()
    return actions.filterNot { it.actionId in used }.map { replacements[it.actionId] ?: it }
}

private data class LegacyPairKey(
    val type: String,
    val operation: ChangeOperation,
    val actor: String?,
    val reference: String?,
)
