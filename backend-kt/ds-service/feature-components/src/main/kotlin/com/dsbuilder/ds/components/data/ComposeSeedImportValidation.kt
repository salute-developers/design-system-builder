package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.ComponentConfigRepository
import com.dsbuilder.ds.components.domain.ComponentConfigImportResult
import com.dsbuilder.ds.core.application.CoreCompatibilityIssue
import com.dsbuilder.ds.core.application.DsFailure

/** Преобразует результат импорта и проверки стилей в диагностику выбранного канала. */
internal class ComposeSeedImportValidation(private val channel: String) {
    fun compatibilityFailure(version: String, issue: CoreCompatibilityIssue): DsFailure {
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

    fun importFailure(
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
