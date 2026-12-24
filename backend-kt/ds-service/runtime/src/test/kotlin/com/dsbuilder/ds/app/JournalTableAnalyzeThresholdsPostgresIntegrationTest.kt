package com.dsbuilder.ds.app

import org.flywaydb.core.Flyway
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Каждая таблица дизайн-системы несёт пониженные пороги автоанализа, чтобы статистика успевала за новыми ДС. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalTableAnalyzeThresholdsPostgresIntegrationTest {
    @Test
    fun `every design system table carries lowered analyze thresholds after all migrations`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.start()
            Flyway.configure()
                .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
                .locations("classpath:dsbuilder/ds/db/migration")
                .load()
                .migrate()
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                val tables = connection.createStatement().use { statement ->
                    statement.executeQuery(
                        """
                        SELECT c.relname,
                            (SELECT option_value FROM pg_options_to_table(c.reloptions)
                                WHERE option_name = 'autovacuum_analyze_scale_factor') AS scale_factor,
                            (SELECT option_value FROM pg_options_to_table(c.reloptions)
                                WHERE option_name = 'autovacuum_analyze_threshold') AS threshold
                        FROM pg_class c
                        JOIN pg_attribute a ON a.attrelid = c.oid
                        WHERE c.relkind = 'r'
                          AND c.relnamespace = 'public'::regnamespace
                          AND a.attname = 'design_system_id'
                          AND NOT a.attisdropped
                        ORDER BY c.relname
                        """.trimIndent(),
                    ).use { rows ->
                        buildList {
                            while (rows.next()) {
                                add(Triple(rows.getString(1), rows.getString(2), rows.getString(3)))
                            }
                        }
                    }
                }
                assertTrue("token_value_revisions" in tables.map { it.first }, "фильтр находит таблицы журнала")
                val missing = tables.filterNot { (_, scale, threshold) ->
                    scale != null && threshold != null &&
                        scale.toDouble() <= MAX_SCALE_FACTOR && threshold.toLong() <= MAX_THRESHOLD
                }
                assertEquals(
                    emptyList(),
                    missing,
                    "таблицам с design_system_id нужны autovacuum_analyze_scale_factor <= $MAX_SCALE_FACTOR " +
                        "и autovacuum_analyze_threshold <= $MAX_THRESHOLD в их миграции",
                )
            }
        }
    }

    @Test
    fun `migration analyzes large design system tables and leaves small ones untouched`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.start()
            val flyway = { target: String ->
                Flyway.configure()
                    .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
                    .locations("classpath:dsbuilder/ds/db/migration")
                    .target(target)
                    .load()
                    .migrate()
            }
            flyway("56")
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                connection.createStatement().use {
                    // Только объём для статистики: внешние ключи и триггеры редакций здесь не нужны.
                    it.execute("SET session_replication_role = replica")
                    it.execute(
                        "INSERT INTO design_system_documents (design_system_id) " +
                            "SELECT gen_random_uuid() FROM generate_series(1, $LARGE_ROWS)",
                    )
                }
            }
            flyway("latest")
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                val tables = connection.createStatement().use { statement ->
                    statement.executeQuery(
                        """
                        SELECT c.relname, s.last_analyze IS NOT NULL,
                            pg_relation_size(c.oid) >= $MIN_PAGES * current_setting('block_size')::bigint
                        FROM pg_class c
                        JOIN pg_attribute a ON a.attrelid = c.oid
                        JOIN pg_stat_user_tables s ON s.relid = c.oid
                        WHERE c.relkind = 'r'
                          AND c.relnamespace = 'public'::regnamespace
                          AND a.attname = 'design_system_id'
                          AND NOT a.attisdropped
                        """.trimIndent(),
                    ).use { rows ->
                        buildMap {
                            while (rows.next()) put(rows.getString(1), rows.getBoolean(2) to rows.getBoolean(3))
                        }
                    }
                }
                assertEquals(true to true, tables["design_system_documents"], "большая таблица проанализирована")
                val analyzedSmall = tables.filter { (_, state) -> state.first && !state.second }.keys
                assertEquals(emptySet(), analyzedSmall, "таблицы меньше $MIN_PAGES страниц не анализируются")
            }
        }
    }

    private companion object {
        const val MAX_SCALE_FACTOR = 0.002
        const val MAX_THRESHOLD = 2000L
        const val MIN_PAGES = 64
        const val LARGE_ROWS = 20_000
    }
}
