package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.BaselineSeedScope
import com.dsbuilder.ds.core.application.DesignSystemComponentInitializer
import com.dsbuilder.ds.core.application.DesignSystemInitializationException
import com.dsbuilder.ds.core.application.DesignSystemTokenInitializer
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentCreateExecutor
import com.dsbuilder.ds.core.application.ImportedTokenDefinition
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.designsystems.domain.DesignSystem
import com.dsbuilder.ds.designsystems.domain.DesignSystemId

/** Creates a design system owned by the trusted project. */
class CreateDesignSystemUseCase(
    private val accessPolicy: DsAccessPolicy,
    private val transactions: TransactionRunner,
    private val repository: DesignSystemRepository,
    private val versionBoundaries: VersionBoundaryRepository,
    private val tokenInitializer: DesignSystemTokenInitializer,
    private val componentInitializer: DesignSystemComponentInitializer,
    private val baselineSeed: BaselineSeedScope,
    private val repeatedCreates: IdempotentCreateExecutor,
) {
    /** Performs the execute operation. */
    suspend fun execute(
        context: DsRequestContext,
        command: CreateDesignSystem,
        idempotencyKey: String? = null,
    ): DsResult<DesignSystem> =
        when (val authorization = accessPolicy.require(context, "design-systems:write")) {
            is DsResult.Failure -> authorization
            is DsResult.Success -> transactions.required(context) {
                createInTransaction(context, command, idempotencyKey)
            }
        }

    /** Создаёт систему внутри транзакции вызывающего сценария импорта. */
    suspend fun createInTransaction(
        context: DsRequestContext,
        command: CreateDesignSystem,
        idempotencyKey: String? = null,
        definitions: List<ImportedTokenDefinition> = emptyList(),
    ): DsResult<DesignSystem> = try {
        repeatedCreates.execute(
            context,
            idempotencyKey,
            "create-design-system",
            command,
            { id -> repository.findAccessible(context.projectId, DesignSystemId(id)) },
            {
                repository.createOwned(context.projectId, command).also {
                    versionBoundaries.initializeBaseline(it)
                    // Раскладка шаблонов идёт в окне наполнения: построчные триггеры редакций
                    // не вызываются, целостность проверяется один раз при закрытии окна.
                    baselineSeed.begin(it.id.value)
                    tokenInitializer.initialize(it.id.value, definitions)
                    componentInitializer.initialize(it.id.value)
                    baselineSeed.verify(it.id.value)
                    versionBoundaries.initializeDraft(it.id)
                }
            },
            { it.id.value },
            validateCreate = {
                // Занятое имя отклоняется до раскладки; повтор по ключу сюда не доходит.
                if (repository.isNameTaken(command.name)) DsFailure.Conflict("constraint_conflict") else null
            },
        )
    } catch (failure: DesignSystemInitializationException) {
        DsResult.Failure(failure.failure)
    }
}
