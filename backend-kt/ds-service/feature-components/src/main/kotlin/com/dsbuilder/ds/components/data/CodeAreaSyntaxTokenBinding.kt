package com.dsbuilder.ds.components.data

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

/**
 * Перевод цветов подсветки CodeArea с литералов прежних сидов на токены `syntax.default.*` (change
 * `syntax-color-tokens`) в активном черновике текущей транзакции.
 *
 * Переводятся только значения, которые пользователь не менял: литерал прежнего сида (без учёта регистра и
 * непрозрачного канала `FF`), без `alpha` и цветовой поправки, без платформенных поправок и без значений состояний
 * у того же свойства стиля — в любых конфигурациях и стилях. Остальные значения остаются как есть.
 */
class CodeAreaSyntaxTokenBinding(private val binder: ExposedTokenReferenceBinder = ExposedTokenReferenceBinder()) {
    /** Привязывает значения к токенам [tokens] (имя токена → идентификатор); возвращает число переведённых значений. */
    suspend fun bind(designSystemId: UUID, tokens: Map<String, UUID>): Int {
        val componentIds = ComponentsTable.selectAll().where { ComponentsTable.name eq COMPONENT }
            .map { it[ComponentsTable.id] }
        if (componentIds.isEmpty()) return 0
        val properties = PropertiesTable.selectAll().where {
            (PropertiesTable.componentId inList componentIds) and (PropertiesTable.name inList SEED_LITERALS.keys)
        }.associate { it[PropertiesTable.id] to it[PropertiesTable.name] }
        if (properties.isEmpty()) return 0
        val rowsByToken = sortedMapOf<UUID, MutableSet<UUID>>()
        (variationCandidates(designSystemId, properties.keys) + invariantCandidates(designSystemId, properties.keys))
            .forEach { candidate ->
                val seed = SEED_LITERALS.getValue(properties.getValue(candidate.propertyId))
                val tokenId = tokens[TOKEN_PREFIX + seed.token] ?: return@forEach
                if (normalized(candidate.value) == normalized(seed.literal)) {
                    rowsByToken.getOrPut(tokenId) { sortedSetOf() }.add(candidate.rowId)
                }
            }
        rowsByToken.forEach { (tokenId, rowIds) -> binder.bind(designSystemId, tokenId, rowIds) }
        return rowsByToken.values.sumOf { it.size }
    }

    /** Строка значения, которую можно перевести на ссылку, если её литерал совпадает с литералом прежнего сида. */
    private data class Candidate(val propertyId: UUID, val rowId: UUID, val value: String)

    private fun variationCandidates(designSystemId: UUID, propertyIds: Set<UUID>): List<Candidate> {
        val table = VariationPropertyValuesTable
        val rows = table.selectAll().where {
            (table.designSystemId eq designSystemId) and (table.propertyId inList propertyIds)
        }.toList()
        // Свойство стиля со значениями состояний не переводится: база стала бы ссылкой, а состояния остались литералами.
        val key = { row: ResultRow -> Triple(row[table.appearanceId], row[table.styleId], row[table.propertyId]) }
        val withStates = rows.filter { it[table.stateSetId] != ComponentStateSetsTable.EMPTY_ID }.mapTo(
            hashSetOf(),
            key,
        )
        val plain = rows.filter { row ->
            row[table.stateSetId] == ComponentStateSetsTable.EMPTY_ID && key(row) !in withStates &&
                untouched(row[table.tokenId], row[table.alpha], row[table.adjustment])
        }
        val adjusted = plain.map { it[table.id] }.takeIf { it.isNotEmpty() }?.let { ids ->
            VariationPlatformParamAdjustmentsTable.selectAll()
                .where { VariationPlatformParamAdjustmentsTable.vpvId inList ids }
                .mapTo(hashSetOf()) { it[VariationPlatformParamAdjustmentsTable.vpvId] }
        }.orEmpty()
        return plain.filter { it[table.id] !in adjusted }.mapNotNull { row ->
            row[table.value]?.let { Candidate(row[table.propertyId], row[table.id], it) }
        }
    }

    private fun invariantCandidates(designSystemId: UUID, propertyIds: Set<UUID>): List<Candidate> {
        val table = InvariantPropertyValuesTable
        val rows = table.selectAll().where {
            (table.designSystemId eq designSystemId) and (table.propertyId inList propertyIds)
        }.toList()
        val key = { row: ResultRow -> row[table.appearanceId] to row[table.propertyId] }
        val withStates = rows.filter { it[table.stateSetId] != ComponentStateSetsTable.EMPTY_ID }.mapTo(
            hashSetOf(),
            key,
        )
        val plain = rows.filter { row ->
            row[table.stateSetId] == ComponentStateSetsTable.EMPTY_ID && key(row) !in withStates &&
                untouched(row[table.tokenId], row[table.alpha], row[table.adjustment])
        }
        val adjusted = plain.map { it[table.id] }.takeIf { it.isNotEmpty() }?.let { ids ->
            InvariantPlatformParamAdjustmentsTable.selectAll()
                .where { InvariantPlatformParamAdjustmentsTable.ipvId inList ids }
                .mapTo(hashSetOf()) { it[InvariantPlatformParamAdjustmentsTable.ipvId] }
        }.orEmpty()
        return plain.filter { it[table.id] !in adjusted }.mapNotNull { row ->
            row[table.value]?.let { Candidate(row[table.propertyId], row[table.id], it) }
        }
    }

    /** Литерал без ссылки на токен, без прозрачности и без цветовой поправки. */
    private fun untouched(tokenId: UUID?, alpha: String?, adjustment: String?) =
        tokenId == null && alpha == null && adjustment == null

    private data class Seed(val literal: String, val token: String)

    private companion object {
        const val COMPONENT = "CodeArea"
        const val TOKEN_PREFIX = "syntax.default."

        /** Литералы CodeArea в сидах до появления токенов подсветки и токены, которые их заменяют. */
        val SEED_LITERALS = mapOf(
            "syntaxYellow" to Seed("#F3A912", "yellow"),
            "syntaxOrange" to Seed("#FFB38A", "orange"),
            "syntaxPink" to Seed("#FF4791", "pink"),
            "syntaxSpring" to Seed("#C5FC5F", "spring"),
            "syntaxSkyBlue" to Seed("#8AE6FF", "sky-blue"),
            "syntaxRed" to Seed("#FF8F9A", "red"),
        )

        /** `#RRGGBB` и `#RRGGBBFF` без учёта регистра; прочие строки — как есть, в верхнем регистре. */
        fun normalized(value: String): String =
            value.trim().uppercase().let { if (it.length == 9 && it.endsWith("FF")) it.dropLast(2) else it }
    }
}
