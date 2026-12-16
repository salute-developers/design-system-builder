package com.dsbuilder.ds.components.presentation

import com.dsbuilder.ds.components.application.ImportApiMeta
import com.dsbuilder.ds.components.domain.AliasDeprecation
import com.dsbuilder.ds.components.domain.ApiMetaAlias
import com.dsbuilder.ds.core.domain.CoreReleaseRef
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.dsbuilder.ds.components.domain.CoreProp as DomainCoreProp

/**
 * HTTP body of the API-meta import sent by `dsbuilder components import-api`.
 *
 * The platform meta format (`stateEnum`, `group`, `paramSimpleType`, `attrName`) is parsed by the CLI:
 * the backend receives ready components, properties and states, so a new platform needs no parser here.
 * The property type is a string: its allowed values belong to the stored type vocabulary and an unknown
 * one rejects the entire release atomically.
 */
@Serializable
data class ImportApiMetaRequest(
    /** Platform of the manifest. */
    /** Платформа каталога: web, compose, xml или ios. */
    val platform: String,
    /** Reference information about the meta file. */
    val meta: Meta = Meta(),
    /** Whether the work is rolled back after the report is produced. */
    val dryRun: Boolean = true,
    /** Components carried by the manifest. */
    val components: List<Component>,
    /** Общие состояния, которые выражает генератор платформы. */
    val interactionStates: List<String>? = null,
    /** Координаты передаются отдельно от мета-файла-массива. */
    val coreRelease: Release? = null,
    /** Исходный файл в Base64 без повторной сериализации JSON. */
    val sourceMetaBase64: String? = null,
    /** SHA-256 исходного файла. */
    val metaSha256: String? = null,
    /** Явный неизменяемый канал поставки stable/dev. */
    val channel: String? = null,
    /** Источник сборки. Обрабатывается только маршрутом публикации preview. */
    val publicationSource: PublicationSource? = null,
) {
    /** Реквизиты источника автоматической поставки. */
    @Serializable
    data class PublicationSource(
        /** Вид источника CI. */
        val kind: String,
        /** Номер исходного PR. */
        val pullRequestNumber: Int? = null,
        /** Полный SHA исходного коммита PR. */
        val commit: String? = null,
    )

    /** Координаты Core на HTTP-границе. */
    @Serializable
    data class Release(
        /** Стабильное имя библиотеки Core. */
        val libraryId: String,
        /** Каноническая платформа Core. */
        val platform: String,
        /** Версия Core, явно переданная производителем. */
        val version: String,
    ) {
        /** Преобразует DTO в координаты приложения. */
        fun toDomain() = CoreReleaseRef(libraryId, platform, version)
    }

    /** Reference information about the meta file. */
    @Serializable
    data class Meta(/** File name of the meta (not a path). */ val source: String = "")

    /** One component of the manifest. */
    @Serializable
    data class Component(
        /** Component name. */
        val name: String,
        /** Properties of the component. */
        val properties: List<Property> = emptyList(),
        /** States declared by the component. */
        val states: List<String> = emptyList(),
        /** Описание компонента от производителя меты. */
        val description: String? = null,
        /** Вложенность, определённая Core; не назначения оформлений ДС. */
        val dependencies: List<Dependency> = emptyList(),
        /** Пропсы корня web-компонента ядра (`coreProps` web API-меты); без поля вариации по ним не проверяются. */
        val coreProps: List<CoreProp>? = null,
    )

    /** Проп корня ядра: имя, вид (`string`, `literals`, `boolean`, `other`) и у `literals` значения. */
    @Serializable
    data class CoreProp(
        /** Имя пропа. */
        val name: String,
        /** Вид типа пропа. */
        val kind: String,
        /** Строковые литералы в порядке объявления; только у `literals`. */
        val values: List<String>? = null,
    ) {
        /** Проп приложения или null при неизвестном виде, пустом имени или списке не у `literals`. */
        fun toDomain(): DomainCoreProp? = DomainCoreProp.of(name, kind, values)
    }

    /** Объявленная Core вложенность. */
    @Serializable
    data class Dependency(
        /** Имя вложенного компонента из того же релиза Core. */
        val component: String,
        /** Тип зависимости, объявленной Core: compose. */
        val type: String = "compose",
        /** Порядок вложенного компонента. */
        val order: Int? = null,
    )

    /** One property of the manifest. */
    @Serializable
    data class Property(
        /** Property name. */
        val name: String,
        /** Property type. */
        val type: String,
        /** Platform names: a string (no deprecation information) or `{name, deprecated?: {message}}`. */
        val platformNames: List<JsonElement>? = null,
        /** The earlier single-name field, still accepted from already released CLI versions. */
        val platformName: String? = null,
        /** Optional description. */
        /** Описание компонента от производителя меты. */
        val description: String? = null,
        /** Значение по умолчанию, объявленное Core. */
        val defaultValue: String? = null,
        /** Разрешённые целевые компоненты слота; пусто, если мета их не определяет. */
        val componentTargets: List<String> = emptyList(),
        /** Признак поддержки состояний. */
        val stateSupport: StateSupport? = null,
        /** Допустимые значения свойства `enum` в порядке меты; значение по умолчанию — в [defaultValue]. */
        val values: List<String>? = null,
    )

    /** Признак поддержки состояний свойства. */
    @Serializable
    data class StateSupport(
        /** Имена состояний. */
        val states: List<String>,
        /** Допускается ли сочетание нескольких состояний. */
        val combinations: Boolean,
    )

    /** Checks alias DTO shape before mapping; release and catalog rules belong to CoreMetaValidation. */
    fun valid(): Boolean = platform in componentPlatforms &&
        interactionStates.orEmpty().none(String::isBlank) &&
        components.flatMap {
            it.properties
        }.all { it.aliases() != null && it.stateSupport?.states.orEmpty().none(String::isBlank) } &&
        components.all { component ->
            val props = component.coreProps ?: return@all true
            props.all { it.toDomain() != null } && props.map { it.name }.distinct().size == props.size
        }

    /** Performs the to command operation. */
    fun toCommand() = ImportApiMeta(
        platform,
        meta.source,
        dryRun,
        components.map { component ->
            ImportApiMeta.Component(
                component.name,
                component.properties.map {
                    ImportApiMeta.Property(
                        it.name,
                        it.type,
                        requireNotNull(it.aliases()),
                        it.description,
                        defaultValue = it.defaultValue,
                        componentTargets = it.componentTargets,
                        stateSupport = it.stateSupport?.let { support ->
                            ImportApiMeta.StateSupport(support.states, support.combinations)
                        },
                        values = it.values,
                    )
                },
                component.states,
                component.description,
                component.dependencies.map { ImportApiMeta.Dependency(it.component, it.type, it.order) },
                component.coreProps?.map { requireNotNull(it.toDomain()) },
            )
        },
        interactionStates,
        coreRelease?.toDomain(),
        sourceMetaBase64,
        metaSha256,
        channel,
    )

    /**
     * Platform names without repeats, or null when none is given or one is malformed.
     * `platformNames` wins over the earlier `platformName`.
     */
    private fun Property.aliases(): List<ApiMetaAlias>? {
        val source = when {
            platformNames != null -> platformNames.map { it.alias() ?: return null }.takeIf { it.isNotEmpty() }
            platformName != null && platformName.isNotEmpty() ->
                listOf(ApiMetaAlias(platformName, AliasDeprecation.Unknown))
            else -> null
        }
        return source
    }

    private fun JsonElement.alias(): ApiMetaAlias? = when (this) {
        is JsonPrimitive ->
            if (isString && content.isNotEmpty()) ApiMetaAlias(content, AliasDeprecation.Unknown) else null
        is JsonObject -> {
            val name = (get("name") as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotEmpty() }?.content
            val deprecated = get("deprecated")
            when {
                name == null -> null
                deprecated == null || deprecated is kotlinx.serialization.json.JsonNull ->
                    ApiMetaAlias(name, AliasDeprecation.Current)
                deprecated is JsonObject ->
                    (deprecated["message"] as? JsonPrimitive)?.takeIf { it.isString }
                        ?.let { ApiMetaAlias(name, AliasDeprecation.Deprecated(it.content)) }
                else -> null
            }
        }
        else -> null
    }
}
