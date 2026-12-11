package com.dsbuilder.ds.designsystems.domain

import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

/** Только адрес, операция и ссылки: большие значения не удерживаются в плане отмены. */
internal data class JournalRevertSubject(
    val address: Pair<String, UUID>,
    val created: Boolean,
    val references: Set<UUID>,
) {
    companion object {
        fun from(change: DraftChange): JournalRevertSubject {
            val created = change.operation == ChangeOperation.CREATED
            val value = if (created) change.currentValue else change.previousValue
            val references = value.orEmpty().filterKeys { it.endsWith("_id") }.values.mapNotNull {
                (it as? JsonPrimitive)?.content?.let { raw -> runCatching { UUID.fromString(raw) }.getOrNull() }
            }.toSet()
            return JournalRevertSubject(change.entityType to change.entityId, created, references)
        }
    }
}

/** Восстановление родителей предшествует ссылкам; удаления созданных сущностей идут в обратном порядке. */
internal fun journalRevertOrder(subjects: List<JournalRevertSubject>): List<Pair<String, UUID>> =
    orderSubjects(subjects.filterNot { it.created }, reverse = false) +
        orderSubjects(subjects.filter { it.created }, reverse = true)

private fun orderSubjects(subjects: List<JournalRevertSubject>, reverse: Boolean): List<Pair<String, UUID>> {
    val byId = subjects.groupBy { it.address.second }
    val dependencies = subjects.associate { subject ->
        subject.address to subject.references.flatMap { byId[it].orEmpty() }
            .map { it.address }.filter { it != subject.address }.toMutableSet()
    }
    val children = mutableMapOf<Pair<String, UUID>, MutableList<Pair<String, UUID>>>()
    dependencies.forEach { (child, parents) ->
        parents.forEach { parent -> children.getOrPut(parent) { mutableListOf() }.add(child) }
    }
    val ready = ArrayDeque(dependencies.filterValues { it.isEmpty() }.keys)
    val result = mutableListOf<Pair<String, UUID>>()
    while (ready.isNotEmpty()) {
        val parent = ready.removeFirst()
        result.add(parent)
        children[parent].orEmpty().forEach { child ->
            dependencies.getValue(child).remove(parent)
            if (dependencies.getValue(child).isEmpty()) ready.add(child)
        }
    }
    // Циклические предметные ссылки проверяются обработчиками и отложенными ограничениями БД.
    val emitted = result.toSet()
    result.addAll(subjects.map { it.address }.filterNot { it in emitted })
    return if (reverse) result.reversed() else result
}
