package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.DraftChangeHandler
import com.dsbuilder.ds.core.application.DraftChangeRevertDependents
import com.dsbuilder.ds.core.application.DraftChangeTables
import com.dsbuilder.ds.core.data.BatchJdbc
import java.util.UUID

/**
 * Зависимости отмены, которые следуют из внешних ключей схемы между таблицами журналируемых сущностей.
 *
 * Два направления:
 * - отмена созданной сущности удаляет её устойчивую строку, поэтому вместе с ней отменяются изменения черновика,
 *   чьи устойчивые строки или черновые редакции ссылаются на неё;
 * - отмена изменения восстанавливает последнюю опубликованную редакцию; если та ссылается на сущность, удалённую в
 *   черновике, вместе с изменением отменяется и это удаление.
 *
 * Возвращаются только адреса с техническим изменением в черновике. Ссылки на каталог и служебные таблицы, у которых
 * нет обработчика журнала, не учитываются: их отменой в черновике не исправить.
 */
internal class ForeignKeyRevertDependents(handlers: List<DraftChangeHandler>) : DraftChangeRevertDependents {
    private val tables: Map<String, DraftChangeTables> =
        handlers.mapNotNull { handler -> handler.tables?.let { handler.entityType to it } }.toMap()

    @Volatile
    private var graph: Graph? = null

    override suspend fun required(
        designSystemId: UUID,
        draftId: UUID,
        entities: Collection<Pair<String, UUID>>,
    ): Set<Pair<String, UUID>> {
        val jdbc = BatchJdbc()
        val edges = graph ?: load(jdbc).also { graph = it }
        val found = linkedSetOf<Pair<String, UUID>>()
        entities.groupBy({ it.first }, { it.second }).forEach { (type, ids) ->
            val own = tables[type] ?: return@forEach
            val created = created(jdbc, own, ids, draftId)
            // Изменённые, а не созданные участники ссылок на себя не теряют: обход рёбер не нужен.
            if (created.isNotEmpty()) {
                edges.referencing[type].orEmpty().forEach { found += referencing(jdbc, it, created, draftId) }
            }
            edges.restoring[type].orEmpty().forEach { found += restoring(jdbc, own, it, ids, draftId) }
        }
        // Переданных участников не вычитаем: частичный участник, удаляемый целиком, должен войти в состав полностью.
        return changed(jdbc, found, draftId)
    }

    /** Участники без редакций вне черновика: их отмена удаляет устойчивую строку. */
    private fun created(jdbc: BatchJdbc, own: DraftChangeTables, ids: List<UUID>, draftId: UUID): List<UUID> =
        jdbc.read(
            "SELECT x FROM unnest(?::uuid[]) AS x WHERE NOT EXISTS (" +
                "SELECT 1 FROM ${q(own.revisionTable)} r WHERE r.${q(own.revisionEntityId)} = x " +
                "AND r.${q(own.revisionVersionId)} <> ?)",
            jdbc.uuids(ids),
            draftId,
        ) { it.getObject(1, UUID::class.java) }

    private fun referencing(jdbc: BatchJdbc, edge: Referencing, parents: List<UUID>, draftId: UUID) =
        if (edge.revision) {
            jdbc.read(
                "SELECT DISTINCT ${q(edge.child.revisionEntityId)} FROM ${q(edge.child.revisionTable)} " +
                    "WHERE ${q(edge.child.revisionVersionId)} = ? AND ${q(edge.column)} = ANY(?)",
                draftId,
                jdbc.uuids(parents),
            ) { edge.childType to it.getObject(1, UUID::class.java) }
        } else {
            jdbc.read(
                "SELECT ${q(edge.child.stableId)} FROM ${q(edge.child.stableTable)} WHERE ${q(edge.column)} = ANY(?)",
                jdbc.uuids(parents),
            ) { edge.childType to it.getObject(1, UUID::class.java) }
        }

    /** Сущности, на которые ссылается восстанавливаемая редакция участников и которые удалены в черновике. */
    private fun restoring(
        jdbc: BatchJdbc,
        own: DraftChangeTables,
        edge: Restoring,
        ids: List<UUID>,
        draftId: UUID,
    ): List<Pair<String, UUID>> {
        val referenced = jdbc.read(
            "SELECT DISTINCT ON (${q(own.revisionEntityId)}) ${q(edge.column)} FROM ${q(own.revisionTable)} " +
                "WHERE ${q(own.revisionEntityId)} = ANY(?) AND ${q(own.revisionVersionId)} <> ? " +
                "ORDER BY ${q(own.revisionEntityId)}, ${q(own.revisionSequenceNumber)} DESC",
            jdbc.uuids(ids),
            draftId,
        ) { it.getObject(1, UUID::class.java) }.filterNotNull().distinct()
        if (referenced.isEmpty()) return emptyList()
        val target = edge.target
        return jdbc.read(
            "SELECT ${q(target.revisionEntityId)} FROM ${q(target.revisionTable)} " +
                "WHERE ${q(target.revisionEntityId)} = ANY(?) AND ${q(target.revisionVersionId)} = ? " +
                "AND ${q(target.revisionDeleted)}",
            jdbc.uuids(referenced),
            draftId,
        ) { edge.targetType to it.getObject(1, UUID::class.java) }
    }

    private fun changed(jdbc: BatchJdbc, found: Set<Pair<String, UUID>>, draftId: UUID): Set<Pair<String, UUID>> {
        if (found.isEmpty()) return emptySet()
        val existing = found.chunked(CHUNK).flatMap { chunk ->
            jdbc.read(
                "SELECT entity_type, entity_id FROM entity_edit_states " +
                    "WHERE design_system_version_id = ? AND revision > 0 AND entity_id = ANY(?)",
                draftId,
                jdbc.uuids(chunk.map { it.second }.distinct()),
            ) { it.getString(1) to it.getObject(2, UUID::class.java) }
        }.toSet()
        return found.filterTo(linkedSetOf()) { it in existing }
    }

    /** Строит граф ссылок между таблицами обработчиков по каталогу PostgreSQL текущей схемы. */
    private fun load(jdbc: BatchJdbc): Graph {
        val byStable = tables.entries.associateBy({ it.value.stableTable }, { it.key })
        val byRevision = tables.entries.associateBy({ it.value.revisionTable }, { it.key })
        val referencing = mutableMapOf<String, MutableList<Referencing>>()
        val restoring = mutableMapOf<String, MutableList<Restoring>>()
        jdbc.read(FOREIGN_KEYS) { rows ->
            ForeignKey(
                rows.getString(1),
                rows.getString(2),
                (rows.getArray(3).array as Array<*>).map { it.toString() },
                (rows.getArray(4).array as Array<*>).map { it.toString() },
            )
        }.forEach { key ->
            // Дизайн-система не создаётся и не удаляется черновиком: ссылки на неё не дают зависимостей.
            val parentType = byStable[key.parent]?.takeIf { it != DESIGN_SYSTEM } ?: return@forEach
            val parent = tables.getValue(parentType)
            val column = key.parentColumns.indexOf(parent.stableId).takeIf { it >= 0 }
                ?.let { key.childColumns[it] } ?: return@forEach
            byStable[key.child]?.let { childType ->
                referencing.getOrPut(parentType, ::mutableListOf) +=
                    Referencing(childType, tables.getValue(childType), column, revision = false)
            }
            byRevision[key.child]?.let { childType ->
                val child = tables.getValue(childType)
                if (column == child.revisionEntityId) return@let
                referencing.getOrPut(parentType, ::mutableListOf) += Referencing(childType, child, column, true)
                restoring.getOrPut(childType, ::mutableListOf) += Restoring(parentType, parent, column)
            }
        }
        return Graph(referencing, restoring)
    }

    private data class ForeignKey(
        val child: String,
        val parent: String,
        val childColumns: List<String>,
        val parentColumns: List<String>,
    )

    /** Ссылка из устойчивой строки или черновой редакции [childType] на родителя. */
    private data class Referencing(
        val childType: String,
        val child: DraftChangeTables,
        val column: String,
        val revision: Boolean,
    )

    /** Ссылка из редакции участника на устойчивую строку [targetType]. */
    private data class Restoring(val targetType: String, val target: DraftChangeTables, val column: String)

    private data class Graph(
        val referencing: Map<String, List<Referencing>>,
        val restoring: Map<String, List<Restoring>>,
    )

    private companion object {
        const val CHUNK = 500
        const val DESIGN_SYSTEM = "design-system"
        val FOREIGN_KEYS = """
            SELECT child.relname, parent.relname,
              ARRAY(SELECT a.attname::text FROM unnest(c.conkey) WITH ORDINALITY AS k(attnum, ord)
                JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = k.attnum ORDER BY k.ord),
              ARRAY(SELECT a.attname::text FROM unnest(c.confkey) WITH ORDINALITY AS k(attnum, ord)
                JOIN pg_attribute a ON a.attrelid = c.confrelid AND a.attnum = k.attnum ORDER BY k.ord)
            FROM pg_constraint c
            JOIN pg_class child ON child.oid = c.conrelid
            JOIN pg_class parent ON parent.oid = c.confrelid
            JOIN pg_namespace n ON n.oid = child.relnamespace
            WHERE c.contype = 'f' AND n.nspname = current_schema()
            ORDER BY c.conname
        """.trimIndent()

        fun q(identifier: String) = "\"" + identifier.replace("\"", "\"\"") + "\""
    }
}
