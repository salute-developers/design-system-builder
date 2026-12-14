package com.dsbuilder.ds.app

import java.net.URI
import java.net.URISyntaxException

/**
 * Environment-backed immutable runtime configuration.
 *
 * @property port Ktor HTTP port
 * @property databaseUrl PostgreSQL JDBC URL
 * @property databaseUser PostgreSQL username
 * @property databasePassword PostgreSQL password
 * @property databasePoolSize maximum Hikari pool size
 * @property databaseConnectionTimeoutMs pool connection timeout
 * @property authorizationPolicyPath optional authorization policy override
 * @property runFlyway whether Flyway migration and validation run at startup
 * @property adoptExistingSchema whether the verified legacy schema is baselined
 * @property expectedSchemaFingerprint reviewed fingerprint required for adoption
 * @property composeSeedCoreChannel канал библиотеки UIKit Compose для новых дизайн-систем
 * @property webSeedCoreChannel канал библиотеки plasma-new-hope для новых дизайн-систем
 * @property projectsServiceUrl адрес standalone projects-service для повторной проверки прав.
 * @property projectsInternalApiKey ключ внутреннего access-check standalone сервиса.
 * @property composePreviewPlugin storages and limits of Compose and web preview plugin publication
 * @property publishSyncGateway базовый адрес шлюза синхронизации после публикации ДС.
 * @property publishSyncToken токен шлюза синхронизации после публикации ДС.
 */
data class DsServiceConfiguration(
    val port: Int,
    val databaseUrl: String,
    val databaseUser: String,
    val databasePassword: String,
    val databasePoolSize: Int,
    val databaseConnectionTimeoutMs: Long,
    val authorizationPolicyPath: String?,
    val runFlyway: Boolean,
    val adoptExistingSchema: Boolean,
    val expectedSchemaFingerprint: String?,
    val composePreviewPlugin: ComposePreviewPluginConfiguration = ComposePreviewPluginConfiguration(),
    val projectsServiceUrl: String = "http://projects-service:8082",
    val projectsInternalApiKey: String = "",
    val composeSeedCoreChannel: String = "stable",
    val webSeedCoreChannel: String = "stable",
    val publishSyncGateway: String = "",
    val publishSyncToken: String = "",
) {
    init {
        require(webSeedCoreChannel in setOf("dev", "stable")) {
            "DS_WEB_SEED_CORE_CHANNEL must be dev or stable"
        }
        require(composeSeedCoreChannel in setOf("dev", "stable")) {
            "DS_COMPOSE_SEED_CORE_CHANNEL must be dev or stable"
        }
    }

    /** Проверенный адрес шлюза синхронизации, если он задан. */
    val publishSyncGatewayUri: URI? = publishSyncGateway.takeIf(String::isNotBlank)?.let(::validateSyncGateway)

    companion object {
        private const val MAX_PORT = 65_535
        private const val SYNC_GATEWAY_ERROR =
            "DS_PUBLISH_SYNC_GATEWAY должен быть базовым HTTPS-адресом с хостом и допустимым портом, " +
                "без логина, пароля, параметров запроса и фрагмента"

        private fun validateSyncGateway(value: String): URI {
            val uri = try {
                URI(value.trim())
            } catch (_: URISyntaxException) {
                throw IllegalArgumentException(SYNC_GATEWAY_ERROR)
            }
            require(uri.scheme.equals("https", ignoreCase = true) && uri.host != null) { SYNC_GATEWAY_ERROR }
            require(uri.port == -1 || uri.port in 1..MAX_PORT) { SYNC_GATEWAY_ERROR }
            require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) { SYNC_GATEWAY_ERROR }
            return uri
        }

        /** Reads and validates the service configuration from [environment]. */
        fun fromEnvironment(environment: Map<String, String> = System.getenv()): DsServiceConfiguration =
            DsServiceConfiguration(
                port = environment["DS_SERVICE_PORT"]?.toIntOrNull() ?: DEFAULT_PORT,
                databaseUrl = environment["DS_DATABASE_URL"]
                    ?: "jdbc:postgresql://localhost:5433/design_system_builder",
                databaseUser = environment["DS_DATABASE_USER"] ?: "postgres",
                databasePassword = environment["DS_DATABASE_PASSWORD"] ?: "postgres",
                databasePoolSize = environment["DS_DATABASE_POOL_SIZE"]?.toIntOrNull() ?: 10,
                databaseConnectionTimeoutMs = environment["DS_DATABASE_CONNECTION_TIMEOUT_MS"]?.toLongOrNull() ?: 5_000,
                authorizationPolicyPath = environment["AUTHORIZATION_POLICY_PATH"],
                runFlyway = environment["DS_FLYWAY_ENABLED"]?.toBooleanStrictOrNull() ?: true,
                adoptExistingSchema = environment["DS_FLYWAY_ADOPT_EXISTING"]?.toBooleanStrictOrNull() ?: false,
                expectedSchemaFingerprint = environment["DS_EXPECTED_SCHEMA_SHA256"],
                projectsServiceUrl = environment["PROJECTS_SERVICE_URL"] ?: "http://projects-service:8082",
                projectsInternalApiKey = environment["PROJECTS_INTERNAL_API_KEY"].orEmpty(),
                composeSeedCoreChannel = environment["DS_COMPOSE_SEED_CORE_CHANNEL"] ?: "stable",
                webSeedCoreChannel = environment["DS_WEB_SEED_CORE_CHANNEL"] ?: "stable",
                composePreviewPlugin = ComposePreviewPluginConfiguration.fromEnvironment(environment),
                publishSyncGateway = environment["DS_PUBLISH_SYNC_GATEWAY"].orEmpty(),
                publishSyncToken = environment["DS_PUBLISH_SYNC_TOKEN"].orEmpty(),
            )

        private const val DEFAULT_PORT = 8085
    }
}
