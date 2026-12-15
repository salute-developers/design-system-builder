package com.dsbuilder.ds.themes.data

import com.dsbuilder.ds.core.data.BatchJdbc
import java.util.UUID

/** Точные связи создания токенов в метаданных текущей границы версии. */
internal fun registerTokenCreation(designSystemId: UUID, tokenIds: Collection<UUID>, ownerTokenId: UUID?) {
    if (tokenIds.isEmpty()) return
    val jdbc = BatchJdbc()
    val boundary = themeDraft(designSystemId)?.get(ThemeVersionBoundariesTable.id) ?: return
    val action = if (ownerTokenId == null) {
        jdbc.read<UUID?>("SELECT nullif(current_setting('ds.journal_action_id', true), '')::uuid") {
            it.getObject(1, UUID::class.java)
        }.singleOrNull()
    } else {
        jdbc.read<UUID?>(
            "SELECT creation_action_id FROM entity_edit_states " +
                "WHERE design_system_version_id=? AND entity_type='token' AND entity_id=?",
            boundary,
            ownerTokenId,
        ) { it.getObject(1, UUID::class.java) }.singleOrNull()
    } ?: return
    jdbc.query(
        "UPDATE entity_edit_states SET creation_action_id=?, journal_action_id=? " +
            "WHERE design_system_version_id=? AND entity_type='token' AND entity_id=ANY(?) " +
            "AND creation_action_id IS NULL",
        action,
        action,
        boundary,
        jdbc.uuids(tokenIds),
    )
    jdbc.query(
        "UPDATE journal_actions SET revision=txid_current(), changed_at=journal_command_time() " +
            "WHERE design_system_version_id=? AND action_id=?",
        boundary,
        action,
    )
}

/** Включает сохранение действия только для полного набора токенов с общим созданием. */
internal fun preserveTokenCreation(designSystemId: UUID, tokenIds: Collection<UUID>): Boolean {
    val jdbc = BatchJdbc()
    val boundary = themeDraft(designSystemId)?.get(ThemeVersionBoundariesTable.id) ?: return false
    // Проверяем весь явный состав: совпадение имён при чтении семейства не доказывает общего создания.
    val actions = jdbc.read<UUID?>(
        "SELECT creation_action_id FROM entity_edit_states " +
            "WHERE design_system_version_id=? AND entity_type='token' AND entity_id=ANY(?)",
        boundary,
        jdbc.uuids(tokenIds),
    ) { it.getObject(1, UUID::class.java) }
    val sameCreation = tokenIds.isNotEmpty() && actions.size == tokenIds.toSet().size &&
        actions.none { it == null } && actions.distinct().size == 1
    jdbc.query(
        "SELECT set_config('ds.journal_creation_tokens', ?, true)",
        if (sameCreation) tokenIds.joinToString(",", "{", "}") else "",
    )
    return sameCreation
}
