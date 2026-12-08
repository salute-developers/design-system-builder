package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.ComponentConfigRepository
import com.dsbuilder.ds.components.domain.ComponentConfigImportResult
import com.dsbuilder.ds.core.application.CoreCompatibilityIssue
import com.dsbuilder.ds.core.application.DsFailure

private val incompatibilityMessages = mapOf(
    "CORE_COMPONENT_REMOVED" to "компонент отсутствует в Core",
    "CORE_PROPERTY_REMOVED" to "свойство отсутствует в Core",
    "CORE_VALUE_TYPE_CONFLICT" to "тип свойства не подходит для значения стартового стиля",
    "CORE_PLATFORM_PARAM_REMOVED" to "в Core отсутствует параметр платформы, используемый стилем",
    "CORE_COMPONENT_TARGET_CONFLICT" to "Core запрещает выбранную цель вложенного стиля",
    "CORE_COMPONENT_REFERENCE_UNAVAILABLE" to "вложенный стиль недоступен на этом Core",
)

internal fun CoreCompatibilityIssue.composeSeedFailure(channel: String, version: String): DsFailure {
    val path = listOfNotNull(location.componentName, location.appearanceName, location.propertyName)
        .joinToString("/")
    val states = location.states.joinToString()
    val message = when (code) {
        "CORE_TOKEN_UNAVAILABLE" ->
            return invalidComposeSeed("$path: недоступен токен ${storedValue?.tokenName.orEmpty()}")
        "CORE_STATE_REMOVED" -> "состояние $states отсутствует в Core"
        "CORE_STATE_SET_UNSUPPORTED" -> "свойство не поддерживает состояния $states"
        else -> incompatibilityMessages[code] ?: "назначение стартового стиля несовместимо"
    }
    return incompatible(channel, version, "$path: $message ($code)")
}

private fun incompatible(channel: String, version: String, reason: String) = DsFailure.Unprocessable(
    "COMPOSE_SEED_CORE_INCOMPATIBLE",
    "Стартовые стили несовместимы с Compose Core $version в канале $channel. $reason",
    mapOf("version" to version, "channel" to channel),
)

internal fun ComponentConfigRepository.ImportAttempt.composeSeedFailure(
    channel: String,
    expected: Int,
    version: String,
): DsFailure? =
    when (this) {
        is ComponentConfigRepository.ImportAttempt.Success -> reportFailure(value, expected, channel, version)
        is ComponentConfigRepository.ImportAttempt.Failed -> {
            org.slf4j.LoggerFactory.getLogger(javaClass).error("Compose seed import failed: {}", reason)
            if (coreIncompatible) incompatible(channel, version, reason) else DsFailure.TechnicalFailure
        }
        ComponentConfigRepository.ImportAttempt.NotFound,
        ComponentConfigRepository.ImportAttempt.GlobalForbidden,
        -> DsFailure.TechnicalFailure
    }

private fun reportFailure(
    report: ComponentConfigImportResult,
    expected: Int,
    channel: String,
    version: String,
): DsFailure? =
    with(report) {
        val invalidStyle = rejected.firstOrNull { !it.componentMissing }
        val missing = rejected.firstOrNull { it.componentMissing }
        when {
            unresolvedTokens.isNotEmpty() -> invalidComposeSeed("Отсутствует токен ${unresolvedTokens.first()}")
            invalidStyle != null ->
                invalidComposeSeed("${invalidStyle.componentName}/${invalidStyle.styleName}: ${invalidStyle.reason}")
            missing != null ->
                incompatible(
                    channel,
                    version,
                    "Отсутствует компонент ${missing.componentName} для стиля ${missing.styleName}",
                )
            unresolvedComponentStyles.isNotEmpty() ->
                invalidComposeSeed("Отсутствует вложенный стиль ${unresolvedComponentStyles.first()}")
            unknownProperties.isNotEmpty() ->
                incompatible(channel, version, "Неизвестное свойство ${unknownProperties.first()}")
            unknownStates.isNotEmpty() -> incompatible(
                channel,
                version,
                "Неизвестное состояние ${unknownStates.first()}",
            )
            typeMismatches.isNotEmpty() -> incompatible(channel, version, "Несовместимый тип ${typeMismatches.first()}")
            expected != created -> invalidComposeSeed("Ожидалось $expected стилей, импортировано $created")
            else -> null
        }
    }

internal fun invalidComposeSeed(reason: String) = DsFailure.Unprocessable(
    "COMPOSE_SEED_INVALID",
    "Ошибка стартового набора sdds_serv. $reason. Передайте сообщение администратору.",
    mapOf("seed" to "sdds_serv"),
)
