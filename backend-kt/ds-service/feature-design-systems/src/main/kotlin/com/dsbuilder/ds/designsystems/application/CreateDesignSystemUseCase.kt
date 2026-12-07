package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.BaselineSeedScope
import com.dsbuilder.ds.core.application.ComposeSeedCatalog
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
import com.dsbuilder.ds.core.application.valueOr
import com.dsbuilder.ds.designsystems.domain.DesignSystem
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import java.util.UUID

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
    private val catalog: ComposeSeedCatalog,
) {
    /** Performs the execute operation. */
    @Suppress("ReturnCount") // Каждая предметная ошибка завершает проверку до следующей транзакции.
    suspend fun execute(
        context: DsRequestContext,
        command: CreateDesignSystem,
        idempotencyKey: String? = null,
        composeReleaseId: UUID? = null,
    ): DsResult<DesignSystem> {
        accessPolicy.require(context, "design-systems:write").valueOr { return it }
        var candidate = composeReleaseId
        while (true) {
            val result = transactions.required(context) {
                catalog.awaitCreationSlot()
                createInTransaction(
                    context,
                    command,
                    idempotencyKey,
                    composeReleaseId = candidate,
                    requestedRelease = composeReleaseId,
                )
            }
            val problem = (result as? DsResult.Failure)?.error as? DsFailure.Unprocessable
            if (composeReleaseId != null || problem?.code != "COMPOSE_SEED_CORE_INCOMPATIBLE") return result
            val after = candidate ?: UUID.fromString(problem.fields.getValue("nextCursor"))
            val page = transactions.readOnly(context) { catalog.page(after) }.valueOr { return it }
            candidate = page.releases.firstOrNull()?.id ?: return noCompatibleComposeCore(
                page.channel, problem.message, problem.fields - "nextCursor",
            )
        }
    }

    /** Создаёт систему внутри транзакции вызывающего сценария импорта. */
    suspend fun createInTransaction(
        context: DsRequestContext,
        command: CreateDesignSystem,
        idempotencyKey: String? = null,
        definitions: List<ImportedTokenDefinition> = emptyList(),
        composeReleaseId: UUID? = null,
        requestedRelease: UUID? = composeReleaseId,
        creationLease: UUID? = null,
        channel: String? = null,
    ): DsResult<DesignSystem> = try {
        repeatedCreates.execute(
            context,
            idempotencyKey,
            "create-design-system",
            requestedRelease?.let { command to it } ?: command,
            { id -> repository.findAccessible(context.projectId, DesignSystemId(id)) },
            { initialize(context, command, composeReleaseId, definitions, channel) },
            { it.id.value },
            creationLease = creationLease,
            validateCreate = {
                // Занятое имя отклоняется до раскладки; повтор по ключу сюда не доходит.
                if (repository.isNameTaken(command.name)) DsFailure.Conflict("constraint_conflict") else null
            },
        )
    } catch (failure: DesignSystemInitializationException) {
        DsResult.Failure(failure.failure)
    }

    /** Общая раскладка внутри транзакции создания или откатываемой пробы. */
    internal suspend fun initialize(
        context: DsRequestContext,
        command: CreateDesignSystem,
        composeReleaseId: UUID?,
        definitions: List<ImportedTokenDefinition> = emptyList(),
        channel: String? = null,
    ): DesignSystem =
        repository.createOwned(context.projectId, command).also {
            versionBoundaries.initializeBaseline(it)
            // Раскладка шаблонов идёт в окне наполнения: построчные триггеры редакций
            // не вызываются, целостность проверяется один раз при закрытии окна.
            baselineSeed.begin(it.id.value)
            tokenInitializer.initialize(it.id.value, definitions)
            componentInitializer.initialize(it.id.value, composeReleaseId, channel)
            baselineSeed.verify(it.id.value)
            versionBoundaries.initializeDraft(it.id)
        }
}

/** Диагностика последней проверенной версии помогает администратору исправить пакет. */
internal fun noCompatibleComposeCore(channel: String, diagnostic: String, fields: Map<String, String>) =
    DsResult.Failure(
        DsFailure.Unprocessable(
            "COMPOSE_SEED_NO_COMPATIBLE_CORE",
            "В канале $channel нет Core, совместимого со стартовыми стилями. " +
                "Попросите администратора обновить стили или зарегистрировать совместимый релиз. $diagnostic",
            fields,
        ),
    )
