package com.dsbuilder.frontend.feature.components.domain.apimeta

import com.dsbuilder.frontend.core.domain.TargetPlatform

/**
 * Манифест API-меты компонентов: то, что CLI отправляет в backend.
 *
 * Формат исходной меты платформы сюда не попадает. Каждая платформа читает свой формат своим
 * нормализатором, а backend получает одинаковую по форме модель и потому не знает ни
 * `stateEnum`, ни `group`, ни `attrName`.
 *
 * @property components компоненты с их свойствами и состояниями.
 * @property interactionStates общие состояния, которые выражает генератор платформы, из поля `stateSupport` меты;
 * `null`, если мета их не сообщает (мета прежнего генератора или web).
 */
internal data class ApiMetaManifest(
    val components: List<ApiMetaComponent>,
    val interactionStates: List<String>? = null,
) {
    /** Число свойств во всех компонентах. */
    val propertyCount: Int get() = components.sumOf { it.properties.size }

    /** Число состояний во всех компонентах. */
    val stateCount: Int get() = components.sumOf { it.states.size }
}

/**
 * Компонент манифеста.
 *
 * @property name имя компонента; оно же ключ в глобальном слое.
 * @property properties темизируемые свойства компонента.
 * @property states состояния, объявленные кодом компонента, в форме, принятой в конфигурациях.
 * @property coreProps пропсы корня web-компонента ядра; `null` — мета их не несёт, backend не проверяет по ним вариации.
 */
internal data class ApiMetaComponent(
    val name: String,
    val properties: List<ApiMetaProperty>,
    val states: List<String>,
    val dependencies: List<String> = emptyList(),
    val coreProps: List<ApiMetaCoreProp>? = null,
)

/**
 * Проп корня web-компонента ядра.
 *
 * @property kind вид типа: `string`, `literals`, `boolean` или `other`; backend проверяет его сам.
 * @property values строковые литералы в порядке объявления, только у `literals`.
 */
internal data class ApiMetaCoreProp(
    val name: String,
    val kind: String,
    val values: List<String>? = null,
)

/**
 * Свойство компонента.
 *
 * @property name имя свойства; вместе с именем компонента даёт ключ в глобальном слое.
 * @property type тип слота API компонента.
 * @property platformNames имена свойства на платформе запроса: у Compose одно, это `id`; у View — XML-атрибуты,
 * и их может быть несколько (`Avatar.width` → `android:minWidth` и `android:maxWidth`).
 * @property description справочное описание; `null`, если сказать нечего.
 * @property deprecations пометки устаревания по платформенным именам: ключ — имя из [platformNames].
 * Имя без записи актуально (в запрос оно уходит объектом без `deprecated`, и backend снимет прежнюю пометку).
 * @property stateSupport признак поддержки состояний; `null` — нормализатор его не вывел, поле не уходит в запрос,
 * и backend признак не меняет.
 * @property values допустимые значения свойства `enum` в порядке меты; у других типов `null`.
 * @property default значение по умолчанию свойства `enum`.
 */
internal data class ApiMetaProperty(
    val name: String,
    val type: String,
    val platformNames: List<String>,
    val description: String?,
    val deprecations: Map<String, ApiMetaDeprecation> = emptyMap(),
    val stateSupport: ApiMetaStateSupport? = null,
    val componentTargets: List<String> = emptyList(),
    val values: List<String>? = null,
    val default: String? = null,
)

/**
 * Пометка устаревания платформенного имени.
 *
 * @property message сообщение; пустая строка допустима и означает «устарело без сообщения».
 */
internal data class ApiMetaDeprecation(
    val message: String,
)

/**
 * Значение `platform` в запросе к backend для целевой платформы CLI.
 *
 * Словарь backend (`xml`, `compose`, `ios`, `web`) не совпадает со словарём CLI, поэтому
 * соответствие задаётся здесь, а не выводится из имени.
 */
internal fun TargetPlatform.toApiMetaPlatform(): String = API_META_PLATFORMS.getValue(this)

private val API_META_PLATFORMS = mapOf(
    TargetPlatform.COMPOSE to "compose",
    TargetPlatform.ANDROID_VIEW to "xml",
    TargetPlatform.SWIFT_UI to "ios",
    TargetPlatform.REACT to "web",
)
