package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.data.BatchJdbc
import com.dsbuilder.ds.core.data.DraftRevertBatch
import com.dsbuilder.ds.core.data.TransactionCommitChecks
import com.dsbuilder.ds.core.data.clearResolvedSubjectReads
import java.util.UUID

/** Не позволяет производным обновлениям отменить чужое видимое действие. */
internal class JournalRevertGuard(
    private val boundary: UUID,
    private val action: UUID,
    private val allowed: Set<Pair<String, UUID>> = emptySet(),
) {
    /**
     * Пробная отмена: выполняет [mutate], проверки перед фиксацией и сбор затронутых адресов, затем всегда
     * откатывает точку сохранения и сбрасывает кэш чтений, отложенные действия пакета и проверки транзакции, чтобы
     * следующая проба и команда видели состояние до пробы.
     */
    suspend fun probe(mutate: suspend () -> DsResult<Unit>): JournalRevertProbe {
        val jdbc = BatchJdbc()
        createTouched(jdbc)
        jdbc.query("SAVEPOINT journal_revert_probe")
        jdbc.query("SELECT set_config('ds.journal_revert_guard', ?, true)", action.toString())
        return try {
            val result = mutate()
            val commit = TransactionCommitChecks.run()
            when {
                result is DsResult.Failure -> JournalRevertProbe.Failed(result.error)
                commit != null -> JournalRevertProbe.Failed(commit)
                else -> JournalRevertProbe.Succeeded(touched(jdbc).filterNot { it in allowed })
            }
        } finally {
            // После ошибки SQL транзакция прервана до отката: сначала откат, затем сброс состояния пробы.
            jdbc.query("ROLLBACK TO SAVEPOINT journal_revert_probe")
            jdbc.query("SELECT set_config('ds.journal_revert_guard', '', true)")
            jdbc.query("RELEASE SAVEPOINT journal_revert_probe")
            TransactionCommitChecks.clear()
            DraftRevertBatch.cancel()
            clearResolvedSubjectReads()
        }
    }

    suspend fun execute(
        mutate: suspend () -> DsResult<Unit>,
        visible: (List<Pair<String, UUID>>) -> Boolean,
    ): DsResult<Unit> {
        val jdbc = BatchJdbc()
        createTouched(jdbc)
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
        val touched = touched(jdbc).filterNot { it in allowed }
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

    private fun createTouched(jdbc: BatchJdbc) {
        jdbc.query(
            "CREATE TEMP TABLE IF NOT EXISTS journal_revert_touched (" +
                "design_system_version_id uuid, entity_type text, entity_id uuid, " +
                "PRIMARY KEY(design_system_version_id, entity_type, entity_id)) ON COMMIT DROP",
        )
    }

    private fun touched(jdbc: BatchJdbc): List<Pair<String, UUID>> = jdbc.read(
        "SELECT entity_type, entity_id FROM pg_temp.journal_revert_touched " +
            "WHERE design_system_version_id=? ORDER BY entity_type, entity_id",
        boundary,
    ) { it.getString(1) to it.getObject(2, UUID::class.java) }
}
