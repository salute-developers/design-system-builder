package com.dsbuilder.ds.app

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
 * @property migrationUser отдельный пользователь для миграций PostgreSQL
 * @property migrationPassword пароль отдельного пользователя миграций
 * @property composePreviewPlugin storages and limits of Compose and web preview plugin publication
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
    val migrationUser: String? = null,
    val migrationPassword: String? = null,
) {
    init {
        require(webSeedCoreChannel in setOf("dev", "stable")) {
            "DS_WEB_SEED_CORE_CHANNEL must be dev or stable"
        }
        require(composeSeedCoreChannel in setOf("dev", "stable")) {
            "DS_COMPOSE_SEED_CORE_CHANNEL must be dev or stable"
        }
    }

    /** Учётные данные для миграций, если отличаются от runtime. */
    fun migration() = com.dsbuilder.runtime.DatabaseMigration(
        databaseUrl,
        databaseUser,
        databasePassword,
        migrationUser,
        migrationPassword,
    )

    companion object {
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
                migrationUser = environment["DS_MIGRATION_USER"]?.takeIf(String::isNotBlank),
                migrationPassword = environment["DS_MIGRATION_PASSWORD"]?.takeIf(String::isNotBlank),
                composePreviewPlugin = ComposePreviewPluginConfiguration.fromEnvironment(environment),
            )

        private const val DEFAULT_PORT = 8085
    }
}
