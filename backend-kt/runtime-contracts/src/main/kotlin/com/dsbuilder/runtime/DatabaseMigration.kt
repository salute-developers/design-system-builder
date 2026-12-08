package com.dsbuilder.runtime

import java.sql.DriverManager

/** Отдельные учётные данные для изменения схемы PostgreSQL с совместимостью старой конфигурации. */
class DatabaseMigration(
    private val url: String,
    private val runtimeUser: String,
    runtimePassword: String,
    migrationUser: String?,
    migrationPassword: String?,
) {
    init {
        require((migrationUser == null) == (migrationPassword == null)) {
            "Both migration username and password must be configured"
        }
        require(migrationUser == null || (migrationUser.isNotBlank() && !migrationPassword.isNullOrBlank())) {
            "Migration credentials must not be blank"
        }
    }

    /** Пользователь, выполняющий миграции. */
    val username: String = migrationUser ?: runtimeUser

    /** Пароль для подключения миграций. */
    val password: String = migrationPassword ?: runtimePassword

    /** Сериализует миграции и выдачу прав между репликами при разделении ролей. */
    fun <T> run(schema: String, migrate: () -> T): T {
        if (username == runtimeUser) return migrate()
        DriverManager.getConnection(url, username, password).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("SELECT pg_advisory_lock(174823901, 1)")
            }
            val result = migrate()
            connection.autoCommit = false
            val quotedSchema = quote(schema)
            val role = quote(runtimeUser)
            connection.createStatement().use { statement ->
                statement.execute("GRANT USAGE ON SCHEMA $quotedSchema TO $role")
                statement.execute("GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA $quotedSchema TO $role")
                // История миграций остаётся доступной только владельцу схемы.
                connection.prepareStatement(
                    "SELECT tablename FROM pg_catalog.pg_tables WHERE schemaname = ? " +
                        "AND tablename NOT IN ('flyway_schema_history', 'user_settings_schema_history', " +
                        "'projects_schema_history')",
                ).use { query ->
                    query.setString(1, schema)
                    query.executeQuery().use { tables ->
                        while (tables.next()) {
                            val table = "$quotedSchema.${quote(tables.getString(1))}"
                            statement.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE $table TO $role")
                        }
                    }
                }
            }
            connection.commit()
            return result
        }
    }

    private fun quote(identifier: String): String = "\"${identifier.replace("\"", "\"\"")}\""
}
