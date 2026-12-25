package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.authorization.ProjectActorType
import com.dsbuilder.ds.core.application.BaselineSeedScope
import com.dsbuilder.ds.core.application.ComposeSeedCatalog
import com.dsbuilder.ds.core.application.DesignSystemComponentInitializer
import com.dsbuilder.ds.core.application.DesignSystemTokenInitializer
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentCreateExecutor
import com.dsbuilder.ds.core.application.ImportedTokenDefinition
import com.dsbuilder.ds.core.application.SeedPlatforms
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.application.seedResult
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
    private val roles: CreationProjectRole,
    private val documents: DesignDocumentRepository,
) {
    /** Performs the execute operation. */
    suspend fun execute(
        context: DsRequestContext,
        command: CreateDesignSystem,
        idempotencyKey: String? = null,
        composeReleaseId: UUID? = null,
        oauthClient: String? = null,
        platforms: SeedPlatforms = SeedPlatforms(),
    ): DsResult<DesignSystem> {
        accessPolicy.require(context, "design-systems:write").valueOr { return it }
        return withCompatibleCore(
            context,
            composeReleaseId,
            beforeCommit = { verifyCreationAccess(context, oauthClient) },
        ) { compose, web ->
            createInTransaction(
                context,
                command,
                idempotencyKey,
                composeReleaseId = compose,
                requestedRelease = composeReleaseId,
                webSelection = WebSeedSelection(web, null, platforms),
            )
        }
    }

    private suspend fun verifyCreationAccess(context: DsRequestContext, oauthClient: String?) =
        if (context.principal.type == ProjectActorType.USER) {
            roles.currentContext(
                accessPolicy,
                context.actorId,
                context.projectId.value,
                context.globalAdmin,
                oauthClient,
                context.correlationId,
            )
        } else {
            DsResult.Success(context)
        }

    /** Повторяет всю транзакцию вызывающего сценария после несовместимости одной из платформ. */
    @Suppress("ReturnCount") // Подбор заканчивается при успехе, технической ошибке или исчерпании канала.
    internal suspend fun <T> withCompatibleCore(
        context: DsRequestContext,
        composeReleaseId: UUID? = null,
        beforeCommit: suspend () -> DsResult<*> = { DsResult.Success(Unit) },
        attempt: suspend (UUID?, UUID?) -> DsResult<T>,
    ): DsResult<T> {
        var candidate = composeReleaseId
        var webCandidate: UUID? = null
        while (true) {
            val result = transactions.required(context) {
                val created = requireNotNull(catalog.withCreationSlot(wait = true) { attempt(candidate, webCandidate) })
                if (created is DsResult.Success) beforeCommit().valueOr { return@required it }
                created
            }
            val problem = (result as? DsResult.Failure)?.error as? DsFailure.Unprocessable
            if (problem?.code == "WEB_SEED_CORE_INCOMPATIBLE") {
                val after = UUID.fromString(problem.fields.getValue("nextCursor"))
                val page = transactions.readOnly(context) { catalog.webPage(after, null) }.valueOr { return it }
                webCandidate = page.releases.firstOrNull()?.id
                    ?: return noCompatibleWebCore(page.channel, problem.message)
                continue
            }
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
        webSelection: WebSeedSelection? = null,
        channel: String? = null,
    ): DsResult<DesignSystem> = seedResult {
        repeatedCreates.execute(
            context,
            idempotencyKey,
            "create-design-system",
            command.requestBody(webSelection?.platforms ?: SeedPlatforms(), requestedRelease),
            { id -> repository.findAccessible(context.projectId, DesignSystemId(id)) },
            { seedNewSystem(context, command, composeReleaseId, definitions, channel, webSelection) },
            { it.id.value },
            creationLease = creationLease,
            validateCreate = {
                // Занятое имя отклоняется до раскладки; повтор по ключу сюда не доходит.
                if (repository.isNameTaken(command.name)) DsFailure.Conflict("constraint_conflict") else null
            },
        )
    }

    /** Проверяет релиз в отдельной транзакции с обязательным откатом даже при успешной раскладке. */
    internal suspend fun probeComposeRelease(context: DsRequestContext, releaseId: UUID): DsResult<Boolean> =
        transactions.rollback(context) {
            if (!catalog.tryStartProbe()) {
                return@rollback DsResult.Failure(
                    DsFailure.Conflict(
                        "COMPOSE_SEED_PROBE_BUSY",
                        message = "Проверка занята. Повторите запрос этой версии позже.",
                    ),
                )
            }
            val probe = CreateDesignSystem("compose-probe-${UUID.randomUUID()}", "compose-probe", null)
            seedResult { DsResult.Success(seedNewSystem(context, probe, releaseId)) }.valueOr {
                val failure = it.error
                val incompatible = (failure as? DsFailure.Unprocessable)?.code == "COMPOSE_SEED_CORE_INCOMPATIBLE"
                return@rollback if (incompatible) {
                    DsResult.Success(false)
                } else {
                    it
                }
            }
            DsResult.Success(true)
        }

    /** Общая раскладка внутри транзакции создания или откатываемой пробы. */
    private suspend fun seedNewSystem(
        context: DsRequestContext,
        command: CreateDesignSystem,
        composeReleaseId: UUID?,
        definitions: List<ImportedTokenDefinition> = emptyList(),
        channel: String? = null,
        webSelection: WebSeedSelection? = null,
    ): DesignSystem =
        repository.createOwned(context.projectId, command).also {
            versionBoundaries.initializeBaseline(it)
            // Раскладка шаблонов идёт в окне наполнения: построчные триггеры редакций
            // не вызываются, целостность проверяется один раз при закрытии окна.
            baselineSeed.begin(it.id.value)
            tokenInitializer.initialize(it.id.value, definitions)
            if (webSelection == null) {
                componentInitializer.initialize(it.id.value, composeReleaseId, channel)
            } else {
                componentInitializer.initializeNew(
                    it.id.value,
                    composeReleaseId,
                    channel,
                    webSelection.id,
                    webSelection.channel,
                    webSelection.platforms,
                )
            }
            documents.initializeBaseline(it.id.value, it.name)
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
