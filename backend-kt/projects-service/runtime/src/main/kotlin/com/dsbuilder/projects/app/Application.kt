package com.dsbuilder.projects.app

import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.projects.core.DatabaseProvider
import com.dsbuilder.projects.core.DatabaseProviderImpl
import com.dsbuilder.projects.feature.projects.di.ProjectsModule
import com.dsbuilder.projects.feature.projects.presentation.projectsRoutes
import com.dsbuilder.runtime.DatabaseMigration
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.config.ApplicationConfig
import io.ktor.server.config.mergeWith
import io.ktor.server.config.yaml.YamlConfig
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import kotlinx.serialization.json.Json
import org.flywaydb.core.Flyway
import org.koin.dsl.module
import org.koin.ktor.ext.inject
import org.koin.ktor.plugin.Koin
import org.koin.logger.slf4jLogger

/** Настраивает плагины, базу данных и маршруты Projects Service. */
fun Application.module() {
    val configuration = requireNotNull(YamlConfig("dsbuilder/projects/defaults.yaml")).mergeWith(environment.config)
    install(DefaultHeaders)
    install(CallLogging)
    install(ContentNegotiation) {
        json(
            Json {
                ignoreUnknownKeys = true
                explicitNulls = false
            },
        )
    }
    install(Koin) {
        slf4jLogger()
        modules(
            module {
                single<DatabaseProvider> { DatabaseProviderImpl() }
                single { configuration }
            },
            ProjectsModule.beans,
        )
    }

    configureApiDocs()
    logAuthorizationPolicy()
    initDatabase(configuration)
    projectsRoutes(
        internalApiKey = configuration.propertyOrNull("projects.internal.apiKey")?.getString(),
    )
}

private fun Application.logAuthorizationPolicy() {
    val evaluator by inject<PolicyEvaluator>()
    environment.log.info(
        "Loaded authorization policy version={} sha256={}",
        evaluator.diagnostics.policyVersion,
        evaluator.diagnostics.contentSha256,
    )
}

private fun Application.initDatabase(configuration: ApplicationConfig) {
    val databaseProvider by inject<DatabaseProvider>()
    migrateProjects(configuration)
    databaseProvider.init(configuration)
}

/** Создаёт зависимости проектов без установки отдельного Koin. */
fun projectsDependencyModules(
    configuration: io.ktor.server.config.ApplicationConfig,
    evaluator: PolicyEvaluator,
) = listOf(
    module {
        single<DatabaseProvider> {
            migrateProjects(configuration)
            DatabaseProviderImpl().also { it.init(configuration) }
        }
    },
    ProjectsModule.create(configuration, evaluator),
)

private fun migrateProjects(configuration: ApplicationConfig) {
    val url = configuration.property("database.url").getString()
    val migration = DatabaseMigration(
        url,
        configuration.property("database.username").getString(),
        configuration.property("database.password").getString(),
        configuration.propertyOrNull("database.migrationUsername")?.getString()?.takeIf(String::isNotBlank),
        configuration.propertyOrNull("database.migrationPassword")?.getString()?.takeIf(String::isNotBlank),
    )
    migration.run("public") {
        Flyway.configure()
            .dataSource(url, migration.username, migration.password)
            .schemas("public").defaultSchema("public")
            .table("projects_schema_history")
            .baselineOnMigrate(true)
            .baselineVersion("0")
            .locations("classpath:dsbuilder/projects/db/migration")
            .validateMigrationNaming(true)
            .load().migrate()
    }
}
