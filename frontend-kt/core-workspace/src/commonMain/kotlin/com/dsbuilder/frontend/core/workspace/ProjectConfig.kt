package com.dsbuilder.frontend.core.workspace

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray

/**
 * Локальный project-scoped config CLI без raw secrets и environment-specific API URL.
 *
 * @property projectId идентификатор проекта DS Builder.
 * @property designSystemId идентификатор дизайн-системы внутри проекта.
 * @property credential ссылка на runtime-источник project API key.
 * @property tenants downloaded tenant metadata для configured design system.
 * @property palettePath относительный путь до локального `palette.json`.
 * @property platforms целевые платформы проекта как canonical identifiers (`swiftui`, `compose`, …).
 * Хранятся строками: config — модель хранения, разбор значения в доменный тип делает читатель контекста.
 * @property breakpoints экраны адаптивной web-типографики. Хранятся как есть: смысл и проверку значения
 * определяет web-генератор тем. Без значения поле в config не записывается.
 * @property palette источник палитры для `palette fetch`. Без значения поле в config не записывается.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
public data class ProjectConfig(
    public val projectId: String,
    public val designSystemId: String,
    public val credential: CredentialReference,
    public val tenants: List<ProjectConfigTenant> = emptyList(),
    public val palettePath: String? = null,
    public val platforms: List<String> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    public val breakpoints: JsonArray? = null,
    /** Явно выбранная версия; отсутствие оставляет выбор серверу. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    public val version: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    public val palette: ProjectPaletteConfig? = null,
)

/**
 * Источник палитры в `.sdds/config.json`.
 *
 * @property tenant тема (`id`, имя или alias), палитру которой загружает `palette fetch`; без значения —
 * базовая палитра дизайн-системы.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
public data class ProjectPaletteConfig(
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    public val tenant: String? = null,
)

/**
 * Non-secret tenant metadata, сохраненная в `.sdds/config.json`.
 *
 * @property id идентификатор tenant.
 * @property designSystemId идентификатор design system tenant.
 * @property name человекочитаемое имя tenant.
 * @property description описание tenant.
 * @property directoryPath относительный путь до локальной директории tenant.
 * @property alias локальный alias tenant для CLI-команд.
 * @property createdAt timestamp создания tenant.
 * @property updatedAt timestamp последнего обновления tenant.
 */
@Serializable
public data class ProjectConfigTenant(
    public val id: String,
    public val designSystemId: String,
    public val name: String,
    public val description: String?,
    public val directoryPath: String? = null,
    public val alias: String? = null,
    public val createdAt: String,
    public val updatedAt: String,
)

/**
 * Ссылка на env-переменную, из которой CLI читает project API key во время запуска.
 *
 * @property type тип credential reference.
 * @property name имя env-переменной.
 */
@Serializable
public data class CredentialReference(
    public val type: CredentialReferenceType,
    public val name: String = "DSBUILDER_API_KEY",
) {
    init {
        if (type == CredentialReferenceType.PAT_ENV) {
            require(name.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                "PAT env name is invalid."
            }
        }
    }
}

/**
 * Поддерживаемые типы credential reference в `.sdds/config.json`.
 */
@Serializable
public enum class CredentialReferenceType {
    @SerialName("auto")
    AUTO,

    @SerialName("user-session")
    USER_SESSION,

    @SerialName("pat-env")
    PAT_ENV,

    /**
     * API key читается из env-переменной.
     */
    @SerialName("env")
    ENV,
}
