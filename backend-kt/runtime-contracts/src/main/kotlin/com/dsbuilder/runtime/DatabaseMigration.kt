package com.dsbuilder.runtime

import java.sql.Connection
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
            resetDefaultPrivileges(connection, schema)
            val result = migrate()
            connection.autoCommit = false
            grantRuntimePrivileges(connection, schema)
            connection.commit()
            return result
        }
    }

    private fun grantRuntimePrivileges(connection: Connection, schema: String) {
        val quotedSchema = quote(schema)
        val role = quote(runtimeUser)
        val privileges = if (schema == "consent") "SELECT, INSERT" else "SELECT, INSERT, UPDATE, DELETE"
        connection.createStatement().use { statement ->
            statement.execute("REVOKE ALL ON SCHEMA $quotedSchema FROM $role")
            statement.execute("REVOKE CREATE ON SCHEMA $quotedSchema FROM PUBLIC")
            statement.execute("GRANT USAGE ON SCHEMA $quotedSchema TO $role")
            for ((name, owner) in sequences(connection, schema)) {
                val sequence = "$quotedSchema.${quote(name)}"
                statement.execute("REVOKE ALL ON SEQUENCE $sequence FROM $role, PUBLIC")
                if (owner !in migrationTables) {
                    statement.execute("GRANT USAGE, SELECT ON SEQUENCE $sequence TO $role")
                }
            }
            for ((name, columns) in tables(connection, schema)) {
                val table = "$quotedSchema.${quote(name)}"
                statement.execute("REVOKE ALL ON TABLE $table FROM $role, PUBLIC")
                if (columns.isNotEmpty()) {
                    val identifiers = columns.joinToString(", ", transform = ::quote)
                    statement.execute("REVOKE ALL ($identifiers) ON TABLE $table FROM $role, PUBLIC")
                }
                if (name !in migrationTables) {
                    statement.execute("GRANT $privileges ON TABLE $table TO $role")
                }
            }
        }
    }

    // Global defaults cannot be cancelled by a schema-specific REVOKE.
    private fun resetDefaultPrivileges(connection: Connection, schema: String) {
        val role = quote(runtimeUser)
        val schemaExists = connection.prepareStatement("SELECT to_regnamespace(?) IS NOT NULL").use { query ->
            query.setString(1, quote(schema))
            query.executeQuery().use { rows ->
                rows.next()
                rows.getBoolean(1)
            }
        }
        val scopes = listOf("") + if (schemaExists) listOf(" IN SCHEMA ${quote(schema)}") else emptyList()
        connection.createStatement().use { statement ->
            for (scope in scopes) {
                statement.execute("ALTER DEFAULT PRIVILEGES$scope REVOKE ALL ON TABLES FROM $role, PUBLIC")
                statement.execute("ALTER DEFAULT PRIVILEGES$scope REVOKE ALL ON SEQUENCES FROM $role, PUBLIC")
            }
        }
    }

    private fun sequences(connection: Connection, schema: String): List<Pair<String, String?>> =
        connection.prepareStatement(
            """
            SELECT sequence.relname, owner.relname
            FROM pg_catalog.pg_class sequence
            JOIN pg_catalog.pg_namespace namespace ON namespace.oid = sequence.relnamespace
            LEFT JOIN pg_catalog.pg_depend dependency ON dependency.classid = 'pg_class'::regclass
                AND dependency.objid = sequence.oid AND dependency.deptype IN ('a', 'i')
                AND dependency.refclassid = 'pg_class'::regclass AND dependency.refobjsubid > 0
            LEFT JOIN pg_catalog.pg_class owner ON owner.oid = dependency.refobjid
            WHERE sequence.relkind = 'S' AND namespace.nspname = ?
            """.trimIndent(),
        ).use { query ->
            query.setString(1, schema)
            query.executeQuery().use { rows ->
                buildList { while (rows.next()) add(rows.getString(1) to rows.getString(2)) }
            }
        }

    private fun tables(connection: Connection, schema: String): Map<String, List<String>> =
        connection.prepareStatement(
            """
            SELECT relation.relname, attribute.attname
            FROM pg_catalog.pg_class relation
            JOIN pg_catalog.pg_namespace namespace ON namespace.oid = relation.relnamespace
            LEFT JOIN pg_catalog.pg_attribute attribute ON attribute.attrelid = relation.oid
                AND attribute.attnum > 0 AND NOT attribute.attisdropped AND attribute.attacl IS NOT NULL
            WHERE namespace.nspname = ? AND relation.relkind IN ('r', 'p')
            """.trimIndent(),
        ).use { query ->
            query.setString(1, schema)
            query.executeQuery().use { rows ->
                val tables = mutableMapOf<String, MutableList<String>>()
                while (rows.next()) {
                    val columns = tables.getOrPut(rows.getString(1)) { mutableListOf() }
                    rows.getString(2)?.let(columns::add)
                }
                tables
            }
        }

    private fun quote(identifier: String): String = "\"${identifier.replace("\"", "\"\"")}\""

    private companion object {
        val migrationTables = setOf(
            "flyway_schema_history",
            "user_settings_schema_history",
            "projects_schema_history",
            "v15_color_token_backup",
            "v25_typography_backup",
        )
    }
}
