package com.dsbuilder.ds.app

import com.dsbuilder.ds.components.data.CodeAreaSyntaxTokenBinding
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.data.ExposedTransactionRunner
import com.dsbuilder.ds.core.data.PostgresTransactionFailureMapper
import com.dsbuilder.ds.themes.data.SyntaxThemeTokens
import io.ktor.server.application.Application
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.jetbrains.exposed.v1.core.UUIDColumnType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.slf4j.LoggerFactory
import java.util.UUID

/**
 * Разовая задача старта `ds-service`: токены подсветки кода `syntax.*`, их значения в темах и ссылки CodeArea для
 * дизайн-систем, созданных до их появления (change `syntax-color-tokens`).
 *
 * Список дизайн-систем фиксирует миграция `V43__syntax_tokens_backfill.sql`. Каждая дизайн-система обрабатывается в
 * своей транзакции вне HTTP-запроса и пишется только в активный черновик; журнал получает автора `system`. Отметка
 * выполнения ставится в той же транзакции, поэтому повторный запуск ничего не меняет. Ошибка одной дизайн-системы
 * пишется в журнал сервиса и не останавливает остальные: необработанная повторится при следующем старте.
 */
class SyntaxTokensBackfill(
    private val transactions: TransactionRunner,
    private val tokens: SyntaxThemeTokens = SyntaxThemeTokens(),
    private val codeArea: CodeAreaSyntaxTokenBinding = CodeAreaSyntaxTokenBinding(),
) {
    /** Обрабатывает дизайн-системы без отметки и возвращает число обработанных. */
    suspend fun run(): Int {
        val pending = when (val result = transactions.readOnly { DsResult.Success(pending()) }) {
            is DsResult.Success -> result.value
            is DsResult.Failure -> {
                logger.warn("Syntax tokens backfill could not list design systems: {}", result.error)
                return 0
            }
        }
        var processed = 0
        pending.forEach { designSystemId ->
            when (val result = transactions.required { DsResult.Success(backfill(designSystemId)) }) {
                is DsResult.Success -> if (result.value) processed++
                is DsResult.Failure ->
                    logger.warn("Syntax tokens backfill failed for design system {}: {}", designSystemId, result.error)
            }
        }
        if (pending.isNotEmpty()) logger.info("Syntax tokens backfill processed {} design systems", processed)
        return processed
    }

    private fun pending(): List<UUID> = TransactionManager.current().exec(
        "SELECT design_system_id FROM syntax_tokens_backfill WHERE completed_at IS NULL ORDER BY design_system_id",
    ) { rows -> buildList { while (rows.next()) add(rows.getObject(1, UUID::class.java)) } } ?: emptyList()

    private suspend fun backfill(designSystemId: UUID): Boolean {
        val open = TransactionManager.current().exec(
            "SELECT 1 FROM syntax_tokens_backfill WHERE design_system_id = ? AND completed_at IS NULL FOR UPDATE",
            listOf(UUIDColumnType() to designSystemId),
        ) { rows -> rows.next() } ?: false
        if (!open) return false
        if (hasActiveDraft(designSystemId)) {
            val ids = tokens.ensure(designSystemId)
            codeArea.bind(designSystemId, ids)
        }
        TransactionManager.current().exec(
            "UPDATE syntax_tokens_backfill SET completed_at = now() WHERE design_system_id = ?",
            listOf(UUIDColumnType() to designSystemId),
        )
        return true
    }

    /** У дизайн-системы есть черновик, и она не удалена: без черновика писать некуда, опубликованное не меняется. */
    private fun hasActiveDraft(designSystemId: UUID): Boolean = TransactionManager.current().exec(
        """
            SELECT EXISTS (
                SELECT 1 FROM design_system_versions boundary
                JOIN LATERAL (
                    SELECT deleted FROM design_system_revisions revision
                    WHERE revision.design_system_id = boundary.design_system_id
                      AND revision.version_sequence_number <= boundary.sequence_number
                    ORDER BY revision.version_sequence_number DESC LIMIT 1
                ) revision ON NOT revision.deleted
                WHERE boundary.design_system_id = ? AND boundary.status = 'draft'
            )
        """.trimIndent(),
        listOf(UUIDColumnType() to designSystemId),
    ) { rows -> rows.next() && rows.getBoolean(1) } ?: false

    private companion object {
        val logger = LoggerFactory.getLogger(SyntaxTokensBackfill::class.java)
    }
}

/**
 * Запускает [SyntaxTokensBackfill] в фоне после старта: HTTP не ждёт её завершения, а ошибка задачи только пишется
 * в лог и не останавливает сервис.
 */
@Suppress("TooGenericExceptionCaught") // любая ошибка фоновой задачи не должна ронять сервис
fun Application.launchSyntaxTokensBackfill(runtime: DsRuntime) {
    val backfill = SyntaxTokensBackfill(ExposedTransactionRunner(runtime.database, PostgresTransactionFailureMapper()))
    launch(Dispatchers.IO) {
        try {
            backfill.run()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            LoggerFactory.getLogger(SyntaxTokensBackfill::class.java).error("Syntax tokens backfill failed", failure)
        }
    }
}
