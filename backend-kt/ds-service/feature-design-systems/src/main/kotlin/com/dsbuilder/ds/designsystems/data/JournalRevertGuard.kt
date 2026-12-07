package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.data.BatchJdbc
import com.dsbuilder.ds.core.data.clearResolvedSubjectReads
import java.util.UUID

/** Не позволяет производным обновлениям отменить чужое видимое действие. */
internal class JournalRevertGuard(
    private val boundary: UUID,
    private val action: UUID,
    private val allowed: Set<Pair<String, UUID>> = emptySet(),
) {
    suspend fun execute(
        mutate: suspend () -> DsResult<Unit>,
        visible: (List<Pair<String, UUID>>) -> Boolean,
    ): DsResult<Unit> {
        val jdbc = BatchJdbc()
        jdbc.query(
            "CREATE TEMP TABLE IF NOT EXISTS journal_revert_touched (" +
                "design_system_version_id uuid, entity_type text, entity_id uuid, " +
                "PRIMARY KEY(design_system_version_id, entity_type, entity_id)) ON COMMIT DROP",
        )
        jdbc.query("SAVEPOINT journal_revert_guard")
        jdbc.query("SELECT set_config('ds.journal_revert_guard', ?, true)", action.toString())
        return try {
            guarded(jdbc, mutate, visible)
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            jdbc.query("ROLLBACK TO SAVEPOINT journal_revert_guard")
            clearResolvedSubjectReads()
            throw failure
        } finally {
            jdbc.query("SELECT set_config('ds.journal_revert_guard', '', true)")
            jdbc.query("RELEASE SAVEPOINT journal_revert_guard")
        }
    }

    private suspend fun guarded(
        jdbc: BatchJdbc,
        mutate: suspend () -> DsResult<Unit>,
        visible: (List<Pair<String, UUID>>) -> Boolean,
    ): DsResult<Unit> {
        val result = mutate()
        val touched = jdbc.read(
            "SELECT entity_type, entity_id FROM pg_temp.journal_revert_touched " +
                "WHERE design_system_version_id=? ORDER BY entity_type, entity_id",
            boundary,
        ) { it.getString(1) to it.getObject(2, UUID::class.java) }.filterNot { it in allowed }
        if (result is DsResult.Failure || touched.isEmpty()) return result
        jdbc.query("ROLLBACK TO SAVEPOINT journal_revert_guard")
        clearResolvedSubjectReads()
        return if (touched.chunked(500).any(visible)) {
            DsResult.Failure(DsFailure.Conflict("REVERT_DEPENDENCY_CONFLICT"))
        } else {
            // Скрытые технические редакции допустимо восстановить вместе с их родителем.
            jdbc.query("SELECT set_config('ds.journal_revert_guard', '', true)")
            mutate()
        }
    }
}
