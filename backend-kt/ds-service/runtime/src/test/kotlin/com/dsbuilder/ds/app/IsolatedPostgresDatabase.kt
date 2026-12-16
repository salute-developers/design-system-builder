package com.dsbuilder.ds.app

import org.flywaydb.core.Flyway
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.utility.MountableFile
import java.io.File
import java.sql.DriverManager
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Отдельная БД сценария: схема копируется из неизменяемого шаблона, данные никогда не разделяются. */
class IsolatedPostgresDatabase private constructor(
    private val server: PostgreSQLContainer<Nothing>,
    private val databaseName: String,
) : AutoCloseable {
    /** Адрес только этой временной БД. */
    val jdbcUrl: String = databaseUrl(server, databaseName)

    /** Пользователь временного сервера. */
    val username: String = server.username

    /** Пароль временного сервера. */
    val password: String = server.password

    private val closed = AtomicBoolean()

    /** Сохраняет только синтетическую БД измерения для одинаковых исходных данных двух версий приложения. */
    fun exportFixture(path: String) {
        File(path).parentFile.mkdirs()
        val result = server.execInContainer(
            "pg_dump",
            "-U",
            username,
            "-Fc",
            "-f",
            "/tmp/$databaseName.dump",
            databaseName,
        )
        check(result.exitCode == 0) { result.stderr }
        server.copyFileFromContainer("/tmp/$databaseName.dump", path)
    }

    /** Восстанавливает снимок в собственной временной БД; исходная версия не получает индексы V18/V19. */
    fun importFixture(path: String, legacy: Boolean) {
        server.copyFileToContainer(MountableFile.forHostPath(path), "/tmp/$databaseName.dump")
        val result = server.execInContainer(
            "pg_restore", "-U", username, "-d", databaseName, "--clean", "--if-exists",
            "--no-owner", "--exit-on-error", "/tmp/$databaseName.dump",
        )
        check(result.exitCode == 0) { result.stderr }
        if (legacy) {
            DriverManager.getConnection(jdbcUrl, username, password).use { connection ->
                connection.createStatement().use {
                    it.execute(
                        "DROP INDEX IF EXISTS token_values_tenant_token_idx; " +
                            "DROP INDEX IF EXISTS token_value_revisions_design_system_idx; " +
                            "DROP INDEX IF EXISTS token_value_revisions_owner_sequence_idx; " +
                            "DROP INDEX IF EXISTS token_revisions_owner_sequence_idx; " +
                            "DELETE FROM flyway_schema_history WHERE version IN ('18','19')",
                    )
                }
            }
        }
        DriverManager.getConnection(jdbcUrl, username, password).use { connection ->
            connection.createStatement().use { it.execute("ANALYZE") }
        }
    }

    /** Обновляет статистику после массовой подготовки данных только собственной тестовой БД. */
    fun analyze() {
        DriverManager.getConnection(jdbcUrl, username, password).use { connection ->
            connection.createStatement().use { it.execute("ANALYZE") }
        }
    }

    /** Удаляет только БД этого сценария, в том числе при незакрытом диагностическом соединении. */
    override fun close() {
        if (closed.get()) return
        DriverManager.getConnection(server.jdbcUrl, username, password).use { connection ->
            connection.createStatement().use { it.execute("DROP DATABASE IF EXISTS \"$databaseName\" WITH (FORCE)") }
        }
        closed.set(true)
    }

    companion object {
        private const val TEMPLATE = "ds_test_template"
        private val servers = mutableMapOf<Int, PostgreSQLContainer<Nothing>>()
        private val templates = mutableSetOf<Int>()
        private val planLogs = mutableSetOf<String>()

        /** Создаёт независимую копию мигрированной схемы на явно выбранной основной версии PostgreSQL. */
        @Synchronized
        fun create(version: Int = 17): IsolatedPostgresDatabase {
            val server = server(version)
            if (version !in templates) {
                prepareTemplate(server)
                templates += version
            }
            return database(server, TEMPLATE)
        }

        /** Пустая БД для реального перехода миграций: последняя схема не подставляется. */
        @Synchronized
        fun empty(version: Int = 16): IsolatedPostgresDatabase = database(server(version), "template0")

        private fun database(server: PostgreSQLContainer<Nothing>, template: String): IsolatedPostgresDatabase {
            val started = System.nanoTime()
            val name = "ds_test_${UUID.randomUUID().toString().replace("-", "")}"
            DriverManager.getConnection(server.jdbcUrl, server.username, server.password).use { connection ->
                connection.createStatement().use { it.execute("CREATE DATABASE \"$name\" TEMPLATE $template") }
            }
            recordPreparation("database", started)
            return IsolatedPostgresDatabase(server, name)
        }

        private fun server(version: Int): PostgreSQLContainer<Nothing> = servers.getOrPut(version) {
            require(version in setOf(16, 17)) { "Unsupported test PostgreSQL version: $version" }
            val postgres = PostgreSQLContainer<Nothing>("postgres:$version-alpine")
            val statistics = System.getenv("DS_QUERY_PERFORMANCE_STATS") == "true"
            if (statistics) postgres.withCommand("postgres", "-c", "shared_preload_libraries=pg_stat_statements")
            val planLog = System.getenv("DS_EDITOR_BUNDLE_PLAN_LOG").orEmpty()
            if (statistics && planLog.isNotBlank()) {
                val destination = File(planLog).absoluteFile
                destination.parentFile.mkdirs()
                if (planLogs.add(destination.path)) destination.writeText("")
                postgres.withLogConsumer { frame -> destination.appendText(frame.utf8String) }
            }
            try {
                val started = System.nanoTime()
                postgres.start()
                recordPreparation("server", started)
                Runtime.getRuntime().addShutdownHook(Thread({ postgres.stop() }, "ds-test-postgres-$version-cleanup"))
                postgres
            } catch (failure: Throwable) {
                postgres.stop()
                throw failure
            }
        }

        private fun prepareTemplate(postgres: PostgreSQLContainer<Nothing>) {
            val started = System.nanoTime()
            try {
                DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                    connection.createStatement().use { it.execute("CREATE DATABASE $TEMPLATE") }
                }
                Flyway.configure()
                    .locations("classpath:dsbuilder/ds/db/migration")
                    .dataSource(databaseUrl(postgres, TEMPLATE), postgres.username, postgres.password)
                    .load().migrate()
                if (System.getenv("DS_QUERY_PERFORMANCE_STATS") == "true") {
                    DriverManager.getConnection(databaseUrl(postgres, TEMPLATE), postgres.username, postgres.password)
                        .use { connection ->
                            connection.createStatement().use { it.execute("CREATE EXTENSION pg_stat_statements") }
                        }
                }
                DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                    connection.createStatement().use { it.execute("ALTER DATABASE $TEMPLATE ALLOW_CONNECTIONS false") }
                }
                recordPreparation("template", started)
            } catch (failure: Throwable) {
                DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                    connection.createStatement().use { it.execute("DROP DATABASE IF EXISTS $TEMPLATE WITH (FORCE)") }
                }
                throw failure
            }
        }

        private fun recordPreparation(phase: String, started: Long) {
            if (System.getenv("DS_VERIFY_DB_TIMINGS") == "true") {
                println("DS_DB_PREPARE $phase ${System.nanoTime() - started}")
            }
        }

        private fun databaseUrl(postgres: PostgreSQLContainer<Nothing>, name: String): String =
            "jdbc:postgresql://${postgres.host}:${postgres.getMappedPort(5432)}/$name?loggerLevel=OFF"
    }
}
