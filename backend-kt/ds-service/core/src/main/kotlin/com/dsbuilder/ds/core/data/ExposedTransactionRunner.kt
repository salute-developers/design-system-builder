package com.dsbuilder.ds.core.data

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsReadOperationCatalog
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentMutationRequest
import com.dsbuilder.ds.core.application.IdempotentReplayException
import com.dsbuilder.ds.core.application.IdempotentRequestLookup
import com.dsbuilder.ds.core.application.IdempotentResponse
import com.dsbuilder.ds.core.application.MAX_IDEMPOTENCY_KEY_LENGTH
import com.dsbuilder.ds.core.application.ModelReadTarget
import com.dsbuilder.ds.core.application.ProjectAccess
import com.dsbuilder.ds.core.application.RequestHash
import com.dsbuilder.ds.core.application.TransactionFailureMapper
import com.dsbuilder.ds.core.application.TransactionRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.core.IColumnType
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.core.UUIDColumnType
import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.sql.Connection
import java.sql.SQLException

/** Executes application work in one JDBC transaction without leaking SQL failures. */
@Suppress("TooGenericExceptionCaught") // any failure of a transaction body is mapped to a closed DsFailure
class ExposedTransactionRunner(
    private val database: Database,
    private val failureMapper: TransactionFailureMapper,
    private val poolState: (() -> Map<String, Int>)? = null,
    private val publicReads: DsReadOperationCatalog =
        DsReadOperationCatalog(emptyList()),
) : TransactionRunner {
    override suspend fun <T> required(block: suspend () -> DsResult<T>): DsResult<T> = execute(readOnly = false) {
        clearDesignSystemScope()
        block()
    }

    override suspend fun <T> required(
        context: DsRequestContext,
        block: suspend () -> DsResult<T>,
    ): DsResult<T> = execute(readOnly = false) {
        if (context.publicRead != null) return@execute DsResult.Failure(DsFailure.Forbidden)
        if (context.versionId != null || context.version != null) {
            return@execute DsResult.Failure(DsFailure.InvalidRequest("historical_version_read_only"))
        }
        configure(context)
        val request = context.mutationRequest
        if (request != null) {
            if (request.key.isBlank() || request.key.length > MAX_IDEMPOTENCY_KEY_LENGTH) {
                return@execute DsResult.Failure(DsFailure.InvalidRequest("invalid_idempotency_key"))
            }
            when (
                val lookup = ExposedIdempotentRequestRepository().lookup(
                    context.projectId,
                    request.key,
                    request.operation,
                    RequestHash.canonical(request.body),
                )
            ) {
                IdempotentRequestLookup.PayloadMismatch ->
                    return@execute DsResult.Failure(DsFailure.Conflict("IDEMPOTENCY_KEY_REUSED"))
                is IdempotentRequestLookup.Replayed -> throw IdempotentReplayException(lookup.response)
                IdempotentRequestLookup.New -> Unit
            }
        }
        configureJournalMutation(context)
        when (val result = block()) {
            is DsResult.Failure -> result
            is DsResult.Success -> {
                // Пустая команда без ключа тоже проверяет систему. Удаление уже проверено до записи,
                // а сохранённые идемпотентные ответы выходят через IdempotentReplayException раньше.
                verifyRequestMutationScope(context.designSystemId)
                // Команда, не взявшая блокировку записи, всё равно не должна подтвердиться в чужом черновике.
                context.designSystemId?.takeIf { context.expectedDraftId != null }?.let(::lockDesignSystemMutation)
                if (request != null) saveMutationResponse(context, request, requireNotNull(result.value))
                result.copy(mutationMetadata = mutationMetadata())
            }
        }
    }

    private suspend fun saveMutationResponse(
        context: DsRequestContext,
        request: IdempotentMutationRequest,
        value: Any,
    ) {
        val encoder = requireNotNull(context.idempotentResponseEncoder) { "Mutation response encoder is required" }
        ExposedIdempotentRequestRepository().save(
            context.projectId,
            request.key,
            context.actorId,
            request.operation,
            RequestHash.canonical(request.body),
            IdempotentResponse(request.responseStatus, encoder(value)),
        )
    }

    override suspend fun <T> rollback(block: suspend () -> DsResult<T>): DsResult<T> = try {
        withContext(Dispatchers.IO) {
            transaction(db = database) {
                clearDesignSystemScope()
                val result = runBlocking { block() }
                rollback()
                result
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: ExposedSQLException) {
        DsResult.Failure(failureMapper.map(failure))
    } catch (failure: SQLException) {
        DsResult.Failure(failureMapper.map(failure))
    }

    override suspend fun <T> rollback(
        context: DsRequestContext,
        block: suspend () -> DsResult<T>,
    ): DsResult<T> = execute(readOnly = false) {
        if (context.publicRead != null) return@execute DsResult.Failure(DsFailure.Forbidden)
        configure(context)
        requireRequestDesignSystemMutable()
        val outcome = block()
        // Пробный прогон выполняет те же проверки перед фиксацией, что и применение, до отката: после него они
        // читали бы уже откатанное состояние.
        val result = if (outcome is DsResult.Success) {
            TransactionCommitChecks.run()?.let { DsResult.Failure(it) } ?: outcome
        } else {
            outcome
        }
        TransactionManager.current().rollback()
        result
    }

    override suspend fun <T> readOnly(block: suspend () -> DsResult<T>): DsResult<T> = execute(readOnly = true) {
        clearDesignSystemScope()
        block()
    }

    override suspend fun <T> readOnly(
        context: DsRequestContext,
        block: suspend () -> DsResult<T>,
    ): DsResult<T> {
        val designSystemId = context.designSystemId
        if (designSystemId != null) {
            return readOnly(context, ModelReadTarget(ModelReadTarget.Kind.DESIGN_SYSTEM, designSystemId)) { block() }
        }
        return execute(readOnly = true) {
            configure(context)
            requireRequestDesignSystemAccessible()
            if (context.versionId != null && !versionAccessible(context)) {
                DsResult.Failure(DsFailure.NotFound)
            } else {
                block()
            }
        }
    }

    override suspend fun <T> readOnly(
        context: DsRequestContext,
        target: ModelReadTarget,
        block: suspend (DsRequestContext) -> DsResult<T>,
    ): DsResult<T> = execute(readOnly = true) {
        configure(context)
        val candidate = context.publicRead
        if (candidate != null && candidate.operation !in publicReads.operations) {
            return@execute DsResult.Failure(DsFailure.Forbidden)
        }
        requireRequestDesignSystemAccessible()
        when (val resolved = ExposedModelReadSelectionResolver().resolve(context, target)) {
            is DsResult.Failure -> resolved
            is DsResult.Success -> {
                configure(resolved.value.context)
                when (val result = block(resolved.value.context)) {
                    is DsResult.Failure -> result
                    is DsResult.Success -> result.copy(readContext = resolved.value.metadata)
                }
            }
        }
    }

    private fun versionAccessible(context: DsRequestContext): Boolean {
        val versionId = requireNotNull(context.versionId)
        val args = mutableListOf<Pair<IColumnType<*>, Any?>>(UUIDColumnType() to versionId)
        val access = if (context.globalAdmin) {
            "TRUE"
        } else {
            args += TextColumnType() to context.projectId.value
            "system.project_id = ?"
        }
        return TransactionManager.current().exec(
            "SELECT EXISTS(" +
                "SELECT 1 FROM design_system_versions boundary " +
                "JOIN design_systems system ON system.id = boundary.design_system_id " +
                "WHERE boundary.id = ? AND boundary.status = 'published' " +
                "AND boundary.snapshot IS NULL AND ds_request_matches_design_system(system.id) AND $access)",
            args,
        ) { rows -> rows.next() && rows.getBoolean(1) } ?: false
    }

    private fun clearDesignSystemScope() {
        // SET LOCAL не создаёт снимок до выбора уровня изоляции глобальной публикацией.
        TransactionManager.current().exec("SET LOCAL ds.design_system_id = ''")
    }

    private fun configure(context: DsRequestContext) {
        TransactionManager.current().putUserData(publicReadScopeKey, context.publicRead != null)
        clearResolvedSubjectReads()
        TransactionManager.current().putUserData(DIAGNOSTIC_CORRELATION, context.correlationId)
        TransactionManager.current().putUserData(requestMutationScopeChecked, false)
        val expectedDraftId = context.expectedDraftId
        if (expectedDraftId != null) {
            TransactionManager.current().putUserData(expectedDraftKey, expectedDraftId)
        } else {
            TransactionManager.current().removeUserData(expectedDraftKey)
        }
        context.expectedCoreSelectionRevision?.let {
            TransactionManager.current().putUserData(expectedCoreSelectionRevision, it)
        }
        TransactionManager.current().exec(
            "SELECT set_config('ds.design_system_id', ?, true)",
            listOf(TextColumnType() to context.designSystemId?.toString().orEmpty()),
        )
        TransactionManager.current().exec(
            "SELECT set_config('ds.actor_id', ?, true)",
            listOf(TextColumnType() to (context.access as? ProjectAccess)?.principal?.actorId.orEmpty()),
        )
        TransactionManager.current().exec(
            "SELECT set_config('ds.project_id', ?, true)",
            listOf(TextColumnType() to context.projectId.value),
        )
        TransactionManager.current().exec(
            "SELECT set_config('ds.system_admin', ?, true)",
            listOf(TextColumnType() to context.globalAdmin.toString()),
        )
        context.baseRevision?.let { revision ->
            TransactionManager.current().exec(
                "SELECT set_config('ds.base_revision', ?, true)",
                listOf(TextColumnType() to revision.toString()),
            )
        }
        context.clientId?.let { clientId ->
            TransactionManager.current().exec(
                "SELECT set_config('ds.client_id', ?, true)",
                listOf(TextColumnType() to clientId),
            )
        }
        TransactionManager.current().exec(
            "SELECT set_config('ds.version_id', ?, true)",
            listOf(TextColumnType() to context.versionId?.toString().orEmpty()),
        )
    }

    private fun mutationMetadata(): String? {
        return TransactionManager.current().exec(
            "SELECT NULLIF(current_setting('ds.mutation_metadata', true), '')",
        ) { rows ->
            if (rows.next()) rows.getString(1) else null
        }
    }

    private suspend fun <T> executeAttempt(
        readOnly: Boolean,
        attempt: Int,
        block: suspend () -> DsResult<T>,
    ): DsResult<T> = withContext(Dispatchers.IO) {
        val diagnostics = TransactionDiagnostics.start(readOnly, attempt, poolState)
        var succeeded = false
        try {
            transaction(db = database) {
                val acquired = connection
                diagnostics?.connected()
                if (diagnostics != null) {
                    registerInterceptor(diagnostics)
                    putUserData(activeTransactionDiagnostics, diagnostics)
                }
                acquired.readOnly = readOnly
                connection.transactionIsolation = if (readOnly) {
                    Connection.TRANSACTION_REPEATABLE_READ
                } else {
                    Connection.TRANSACTION_SERIALIZABLE
                }
                val outcome = runBlocking { block() }
                // Проверки перед фиксацией видят все записи блока; отказ откатывает транзакцию, как отказ блока.
                val result = if (outcome is DsResult.Success) {
                    TransactionCommitChecks.run()?.let { DsResult.Failure(it) } ?: outcome
                } else {
                    outcome
                }
                if (result is DsResult.Failure) rollback()
                result
            }.also { succeeded = it is DsResult.Success }
        } finally {
            diagnostics?.finished(succeeded)
        }
    }

    @Suppress("ReturnCount")
    private suspend fun <T> execute(
        readOnly: Boolean,
        block: suspend () -> DsResult<T>,
    ): DsResult<T> {
        var lastFailure: SQLException? = null
        repeat(if (readOnly) 1 else SERIALIZABLE_ATTEMPTS) { attempt ->
            try {
                return executeAttempt(readOnly, attempt, block)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: CoreSelectionStaleException) {
                return DsResult.Failure(DsFailure.Conflict("CORE_SELECTION_STALE"))
            } catch (_: InaccessibleDesignSystemException) {
                return DsResult.Failure(DsFailure.NotFound)
            } catch (_: DraftChangedException) {
                return DsResult.Failure(DsFailure.Conflict("draft_changed"))
            } catch (_: InvalidModelReadQueryException) {
                return DsResult.Failure(DsFailure.InvalidRequest("INVALID_QUERY"))
            } catch (failure: ExposedSQLException) {
                if (!failure.isRetryableTransactionFailure() || attempt == SERIALIZABLE_ATTEMPTS - 1) {
                    return DsResult.Failure(failureMapper.map(failure))
                }
                lastFailure = failure
            } catch (failure: SQLException) {
                if (!failure.isRetryableTransactionFailure() || attempt == SERIALIZABLE_ATTEMPTS - 1) {
                    return DsResult.Failure(failureMapper.map(failure))
                }
                lastFailure = failure
            }
        }
        return DsResult.Failure(failureMapper.map(requireNotNull(lastFailure)))
    }
}

/**
 * Повторяемые отказы записывающей транзакции. Нарушение уникальности тоже повторяется: при одновременной вставке
 * одного адреса SERIALIZABLE-транзакции PostgreSQL сообщает о конфликте как `23505`, а не `40001`, и повтор видит
 * уже созданную строку. Настоящий дубль после [SERIALIZABLE_ATTEMPTS] попыток отображается как прежде.
 */
private fun Throwable.isRetryableTransactionFailure(): Boolean = generateSequence(this) { it.cause }
    .filterIsInstance<SQLException>()
    .any { it.sqlState in RETRYABLE_SQL_STATES }

private const val SERIALIZATION_FAILURE = "40001"
private const val UNIQUE_VIOLATION = "23505"
private val RETRYABLE_SQL_STATES = setOf(SERIALIZATION_FAILURE, DEADLOCK_DETECTED, UNIQUE_VIOLATION)
private const val DEADLOCK_DETECTED = "40P01"
private const val SERIALIZABLE_ATTEMPTS = 3
