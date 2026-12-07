package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.ComponentConfigRepository
import com.dsbuilder.ds.components.application.ImportComponentConfig
import com.dsbuilder.ds.components.domain.ComponentConfigImportResult
import com.dsbuilder.ds.core.application.CoreCompatibilityIssue
import com.dsbuilder.ds.core.application.DesignSystemComponentInitializer
import com.dsbuilder.ds.core.application.DesignSystemInitializationException
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.data.withCoreReadScope
import org.jetbrains.exposed.v1.core.UUIDColumnType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID

/** Заполняет обе платформы до открытия черновика, используя штатный импортёр Compose. */
internal class BaselineDesignSystemComponentInitializer(
    private val web: GeneratedDesignSystemComponentInitializer,
    private val channel: String,
    private val catalog: ExposedComposeSeedCatalog,
) : DesignSystemComponentInitializer {
    override suspend fun initialize(designSystemId: UUID, composeReleaseId: UUID?) {
        web.initialize(designSystemId)
        val tx = TransactionManager.current()
        val (releaseId, version) = catalog.selected(composeReleaseId)
        val baseline = componentDraft(designSystemId)[ComponentVersionBoundariesTable.id]
        tx.exec(
            "INSERT INTO design_system_version_core_releases(version_id, platform, release_id, selection_mode) " +
                "VALUES (?, 'compose', ?, 'pinned')",
            listOf(UUIDColumnType() to baseline, UUIDColumnType() to releaseId),
        )
        val entries = catalog.seed.contents.entries
        val failure = withCoreReadScope(designSystemId, baseline) {
            val attempt = ComponentConfigImporter().import(
                ImportComponentConfig(
                    designSystemId,
                    "compose",
                    ImportComponentConfig.Meta("sdds_serv", "baseline"),
                    false,
                    entries,
                ),
            )
            importFailure(attempt, entries.size, version)
                ?: ExposedCompatibilityChecker().firstComposeSeedProblem(designSystemId, baseline)?.let {
                    compatibilityFailure(version, it)
                }
        }
        if (composeReleaseId == null && failure is DsFailure.Unprocessable &&
            failure.code == "COMPOSE_SEED_CORE_INCOMPATIBLE"
        ) {
            val details = failure.fields + ("nextCursor" to releaseId.toString())
            throw DesignSystemInitializationException(failure.copy(fields = details))
        }
        failure?.let { throw DesignSystemInitializationException(it) }
    }

    private fun compatibilityFailure(version: String, issue: CoreCompatibilityIssue): DsFailure {
        val location = issue.location
        val path = listOfNotNull(location.componentName, location.appearanceName, location.propertyName)
            .joinToString("/")
        val states = location.states.joinToString()
        val message = when (issue.code) {
            "CORE_TOKEN_UNAVAILABLE" ->
                return invalid("$path: недоступен токен ${issue.storedValue?.tokenName.orEmpty()}")
            "CORE_COMPONENT_REMOVED" -> "компонент отсутствует в Core"
            "CORE_PROPERTY_REMOVED" -> "свойство отсутствует в Core"
            "CORE_VALUE_TYPE_CONFLICT" -> "тип свойства не подходит для значения стартового стиля"
            "CORE_STATE_REMOVED" -> "состояние $states отсутствует в Core"
            "CORE_STATE_SET_UNSUPPORTED" -> "свойство не поддерживает состояния $states"
            "CORE_PLATFORM_PARAM_REMOVED" -> "в Core отсутствует параметр платформы, используемый стилем"
            "CORE_COMPONENT_TARGET_CONFLICT" -> "Core запрещает выбранную цель вложенного стиля"
            "CORE_COMPONENT_REFERENCE_UNAVAILABLE" -> "вложенный стиль недоступен на этом Core"
            else -> "назначение стартового стиля несовместимо"
        }
        return incompatible(version, "$path: $message (${issue.code})")
    }

    private fun incompatible(version: String, reason: String) = DsFailure.Unprocessable(
        "COMPOSE_SEED_CORE_INCOMPATIBLE",
        "Стартовые стили несовместимы с Compose Core $version в канале $channel. $reason",
        mapOf("version" to version, "channel" to channel),
    )

    private fun invalid(reason: String) = DsFailure.Unprocessable(
        "COMPOSE_SEED_INVALID",
        "Ошибка стартового набора sdds_serv. $reason. Передайте сообщение администратору.",
        mapOf("seed" to "sdds_serv"),
    )

    private fun importFailure(
        attempt: ComponentConfigRepository.ImportAttempt,
        expected: Int,
        version: String,
    ): DsFailure? =
        when (attempt) {
            is ComponentConfigRepository.ImportAttempt.Success -> reportFailure(attempt.value, expected, version)
            is ComponentConfigRepository.ImportAttempt.Failed -> {
                org.slf4j.LoggerFactory.getLogger(javaClass).error("Compose seed import failed: {}", attempt.reason)
                if (attempt.coreIncompatible) incompatible(version, attempt.reason) else DsFailure.TechnicalFailure
            }
            ComponentConfigRepository.ImportAttempt.NotFound,
            ComponentConfigRepository.ImportAttempt.GlobalForbidden,
            -> DsFailure.TechnicalFailure
        }

    private fun reportFailure(report: ComponentConfigImportResult, expected: Int, version: String): DsFailure? =
        with(report) {
            val invalidStyle = rejected.firstOrNull { !it.componentMissing }
            val missing = rejected.firstOrNull { it.componentMissing }
            when {
                unresolvedTokens.isNotEmpty() -> invalid("Отсутствует токен ${unresolvedTokens.first()}")
                invalidStyle != null ->
                    invalid("${invalidStyle.componentName}/${invalidStyle.styleName}: ${invalidStyle.reason}")
                missing != null ->
                    incompatible(
                        version,
                        "Отсутствует компонент ${missing.componentName} для стиля ${missing.styleName}",
                    )
                unresolvedComponentStyles.isNotEmpty() ->
                    invalid("Отсутствует вложенный стиль ${unresolvedComponentStyles.first()}")
                unknownProperties.isNotEmpty() ->
                    incompatible(version, "Неизвестное свойство ${unknownProperties.first()}")
                unknownStates.isNotEmpty() -> incompatible(version, "Неизвестное состояние ${unknownStates.first()}")
                typeMismatches.isNotEmpty() -> incompatible(version, "Несовместимый тип ${typeMismatches.first()}")
                expected != created -> invalid("Ожидалось $expected стилей, импортировано $created")
                else -> null
            }
        }
}
