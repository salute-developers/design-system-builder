package com.dsbuilder.ds.app

import com.dsbuilder.ds.components.application.IconAssetStorage
import com.dsbuilder.ds.components.application.IconCatalogSettings
import com.dsbuilder.ds.components.application.PluginArchiveLimits
import com.dsbuilder.ds.components.application.PluginBuildSettings
import com.dsbuilder.ds.components.application.PluginBuildStorage
import com.dsbuilder.ds.components.application.PluginBuildStorageBinding
import com.dsbuilder.ds.components.application.PluginBuildStorages
import com.dsbuilder.ds.components.data.DisabledIconAssetStorage
import com.dsbuilder.ds.components.data.DisabledPluginBuildStorage
import com.dsbuilder.ds.components.data.S3IconAssetStorage
import com.dsbuilder.ds.components.data.S3PluginBuildStorage
import com.dsbuilder.ds.components.domain.PreviewPluginPlatform
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import java.net.URI
import java.time.Duration

/**
 * Настройки хранилищ и публикации preview plugin.
 *
 * Адрес S3, регион, ключи, path-style, лимиты архива и очистка общие для платформ (`DS_PLUGIN_*`). Бакет, префикс
 * и публичный адрес у каждой платформы свои: Compose — `DS_PLUGIN_S3_BUCKET`, `DS_PLUGIN_S3_PREFIX`,
 * `DS_PLUGIN_PUBLIC_BASE_URL`; web — `DS_WEB_PLUGIN_S3_BUCKET`, `DS_WEB_PLUGIN_S3_PREFIX`,
 * `DS_WEB_PLUGIN_PUBLIC_BASE_URL`. Без бакета, ключей и публичного адреса платформы её хранилище считается
 * ненастроенным: публикация отвечает `503`, выдача адреса плагина отвечает `404`.
 */
data class ComposePreviewPluginConfiguration(
    /** Endpoint S3-совместимого хранилища; пусто для AWS. */
    val endpoint: String? = null,
    /** Регион. */
    val region: String = DEFAULT_REGION,
    /** Бакет Compose-плагина. */
    val bucket: String? = null,
    /** Ключ записи. */
    val accessKey: String? = null,
    /** Секрет записи. */
    val secretKey: String? = null,
    /** Адресация path-style (нужна для MinIO). */
    val pathStyle: Boolean = false,
    /** Префикс Compose-плагина в бакете. */
    val prefix: String = "",
    /** Публичный адрес префикса Compose-плагина без завершающего `/`. */
    val publicBaseUrl: String? = null,
    /** Сколько последних билдов платформы хранить кроме активного. */
    val keepBuilds: Int = PluginBuildSettings.DEFAULT_KEEP_BUILDS,
    /** Через сколько часов файлы без строки в БД считаются осиротевшими. */
    val orphanGraceHours: Long = PluginBuildSettings.DEFAULT_ORPHAN_GRACE.toHours(),
    /** Лимиты архива. */
    val limits: PluginArchiveLimits = PluginArchiveLimits(),
    /** Бакет, префикс и публичный адрес web-плагина. */
    val web: PreviewPluginStorageLocation = PreviewPluginStorageLocation(),
    /** Сколько предыдущих загрузок каталога иконок хранить кроме активной. */
    val iconKeepLoads: Int = IconCatalogSettings.DEFAULT_KEEP_LOADS,
    /** Через сколько часов файлы каталога иконок без строки в БД считаются осиротевшими. */
    val iconOrphanGraceHours: Long = IconCatalogSettings.DEFAULT_ORPHAN_GRACE.toHours(),
    /** Префикс каталога иконок в бакете (`DS_ICON_S3_PREFIX`, например `static/icons`); без него — `<префикс плагина>/icons`. */
    val iconPrefix: String? = null,
    /** Публичный адрес каталога иконок (`DS_ICON_PUBLIC_BASE_URL`); задаётся вместе с [iconPrefix]. */
    val iconPublicBaseUrl: String? = null,
    /** Субъект служебной учётки CI из проверенного токена Keycloak. */
    val ciSubject: String? = null,
    /** Политика целевого стенда `dev` или `prod`. */
    val ciEnvironment: String? = null,
    /** Необязательный токен чтения GitHub для проверки состояния PR. */
    val githubReadToken: String? = null,
) {
    /** Префикс иконок: заданный явно либо `icons` внутри префикса Compose-плагина. */
    private val iconsPrefix: String
        get() = iconPrefix?.trim('/')?.takeIf(String::isNotEmpty)
            ?: prefix.trim('/').let { if (it.isEmpty()) "icons" else "$it/icons" }

    /** Публичный адрес иконок: заданный явно либо `icons` под публичным адресом Compose-плагина. */
    private val iconsPublicBaseUrl: String
        get() = iconPublicBaseUrl?.takeIf(String::isNotBlank)
            ?: publicBaseUrl?.let { "${it.trimEnd('/')}/icons" }.orEmpty()

    /**
     * Иконки настроены, если настроен Compose-плагин (бакет, ключи, публичный адрес) и префикс с публичным адресом
     * заданы вместе или оба не заданы: префикс без адреса дал бы клиенту неверные ссылки на SVG.
     */
    fun iconsConfigured() =
        configured(PreviewPluginPlatform.COMPOSE) && iconPrefix.isNullOrBlank() == iconPublicBaseUrl.isNullOrBlank()

    /** Настройки каталога иконок: публичный адрес каталога иконок, хранение и очистка загрузок. */
    fun iconSettings() = IconCatalogSettings(
        publicBaseUrl = iconsPublicBaseUrl,
        keepLoads = iconKeepLoads,
        orphanGrace = Duration.ofHours(iconOrphanGraceHours),
    )

    /** Хранилище SVG иконок в бакете Compose-плагина либо заглушка, если оно не настроено. */
    fun createIconStorage(): IconAssetStorage =
        if (iconsConfigured()) {
            S3IconAssetStorage(s3Client(), requireNotNull(bucket), iconsPrefix)
        } else {
            DisabledIconAssetStorage
        }

    /**
     * Задано ли хранилище [platform] целиком: бакет, ключи и публичный адрес. Хранилище web, ключи которого
     * пересекаются с ключами Compose, считается ненастроенным: иначе очистка одной платформы удаляла бы билды другой.
     */
    fun configured(platform: PreviewPluginPlatform): Boolean {
        val location = location(platform)
        val complete = !location.bucket.isNullOrBlank() && !location.publicBaseUrl.isNullOrBlank() &&
            !accessKey.isNullOrBlank() && !secretKey.isNullOrBlank()
        return when (platform) {
            PreviewPluginPlatform.COMPOSE -> complete
            PreviewPluginPlatform.WEB ->
                complete && !(configured(PreviewPluginPlatform.COMPOSE) && location.overlaps(compose))
        }
    }

    /** Настройки публикации [platform] для use case. */
    fun settings(platform: PreviewPluginPlatform) = PluginBuildSettings(
        publicBaseUrl = location(platform).publicBaseUrl.orEmpty(),
        keepBuilds = keepBuilds,
        orphanGrace = Duration.ofHours(orphanGraceHours),
        limits = limits,
    )

    /** Хранилище [platform] со своими бакетом и префиксом либо заглушка, если оно не настроено. */
    fun createStorage(platform: PreviewPluginPlatform): PluginBuildStorage {
        if (!configured(platform)) return DisabledPluginBuildStorage
        val location = location(platform)
        return S3PluginBuildStorage(s3Client(), requireNotNull(location.bucket), location.prefix)
    }

    /** Клиент S3 с общими для хранилищ адресом, регионом, ключами и адресацией. */
    private fun s3Client(): S3Client {
        val builder = S3Client.builder()
            .region(Region.of(region))
            .credentialsProvider(
                StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)),
            )
            .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(pathStyle).build())
            // AWS SDK с 2.30 по умолчанию шлёт CRC32-сумму каждой записи (aws-chunked с trailer). S3-совместимые
            // хранилища (SberCloud OBS) такую запись отклоняют, поэтому суммы — только где их требует операция.
            .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
            .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
            .httpClientBuilder(UrlConnectionHttpClient.builder())
        endpoint?.takeIf(String::isNotBlank)?.let { builder.endpointOverride(URI.create(it)) }
        return builder.build()
    }

    /** Хранилища всех платформ; [overrides] подменяют хранилище платформы (тесты). */
    fun createStorages(overrides: Map<PreviewPluginPlatform, PluginBuildStorage> = emptyMap()) = PluginBuildStorages(
        PreviewPluginPlatform.entries.associateWith { platform ->
            PluginBuildStorageBinding(overrides[platform] ?: createStorage(platform), settings(platform))
        },
    )

    private val compose: PreviewPluginStorageLocation
        get() = PreviewPluginStorageLocation(bucket, prefix, publicBaseUrl)

    private fun location(platform: PreviewPluginPlatform) = when (platform) {
        PreviewPluginPlatform.COMPOSE -> compose
        PreviewPluginPlatform.WEB -> web
    }

    /** Чтение из переменных окружения. */
    companion object {
        /** Регион по умолчанию. */
        const val DEFAULT_REGION = "us-east-1"

        /** Читает настройки из [environment]; отсутствующие значения оставляют хранилище ненастроенным. */
        fun fromEnvironment(environment: Map<String, String>): ComposePreviewPluginConfiguration {
            fun text(name: String) = environment[name]?.takeIf(String::isNotBlank)
            val defaults = PluginArchiveLimits()
            return ComposePreviewPluginConfiguration(
                ciSubject = text("DS_COMPOSE_PREVIEW_CI_SUBJECT"),
                ciEnvironment = text("DS_COMPOSE_PREVIEW_CI_ENVIRONMENT"),
                githubReadToken = text("DS_PREVIEW_GITHUB_TOKEN"),
                endpoint = text("DS_PLUGIN_S3_ENDPOINT"),
                region = text("DS_PLUGIN_S3_REGION") ?: DEFAULT_REGION,
                bucket = text("DS_PLUGIN_S3_BUCKET"),
                accessKey = text("DS_PLUGIN_S3_ACCESS_KEY"),
                secretKey = text("DS_PLUGIN_S3_SECRET_KEY"),
                pathStyle = text("DS_PLUGIN_S3_PATH_STYLE")?.toBooleanStrictOrNull() ?: false,
                prefix = text("DS_PLUGIN_S3_PREFIX").orEmpty(),
                publicBaseUrl = text("DS_PLUGIN_PUBLIC_BASE_URL"),
                keepBuilds = text("DS_PLUGIN_KEEP_BUILDS")?.toIntOrNull()?.takeIf { it >= 0 }
                    ?: PluginBuildSettings.DEFAULT_KEEP_BUILDS,
                orphanGraceHours = text("DS_PLUGIN_ORPHAN_GRACE_HOURS")?.toLongOrNull()?.takeIf { it >= 0 }
                    ?: PluginBuildSettings.DEFAULT_ORPHAN_GRACE.toHours(),
                limits = PluginArchiveLimits(
                    maxCompressedBytes = text("DS_PLUGIN_MAX_COMPRESSED_BYTES")?.toLongOrNull()
                        ?: defaults.maxCompressedBytes,
                    maxUncompressedBytes = text("DS_PLUGIN_MAX_UNCOMPRESSED_BYTES")?.toLongOrNull()
                        ?: defaults.maxUncompressedBytes,
                    maxEntries = text("DS_PLUGIN_MAX_ENTRIES")?.toIntOrNull() ?: defaults.maxEntries,
                    maxEntryBytes = text("DS_PLUGIN_MAX_ENTRY_BYTES")?.toLongOrNull() ?: defaults.maxEntryBytes,
                    maxPathBytes = defaults.maxPathBytes,
                ),
                iconKeepLoads = text("DS_ICON_KEEP_LOADS")?.toIntOrNull()?.takeIf { it >= 0 }
                    ?: IconCatalogSettings.DEFAULT_KEEP_LOADS,
                iconOrphanGraceHours = text("DS_ICON_ORPHAN_GRACE_HOURS")?.toLongOrNull()?.takeIf { it >= 1 }
                    ?: IconCatalogSettings.DEFAULT_ORPHAN_GRACE.toHours(),
                iconPrefix = text("DS_ICON_S3_PREFIX"),
                iconPublicBaseUrl = text("DS_ICON_PUBLIC_BASE_URL"),
                web = PreviewPluginStorageLocation(
                    bucket = text("DS_WEB_PLUGIN_S3_BUCKET"),
                    prefix = text("DS_WEB_PLUGIN_S3_PREFIX").orEmpty(),
                    publicBaseUrl = text("DS_WEB_PLUGIN_PUBLIC_BASE_URL"),
                ),
            )
        }
    }
}
