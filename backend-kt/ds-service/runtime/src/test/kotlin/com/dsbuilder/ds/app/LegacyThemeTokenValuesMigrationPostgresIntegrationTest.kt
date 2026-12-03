package com.dsbuilder.ds.app

import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import com.dsbuilder.ds.themes.domain.colortokens.ColorValueKind
import com.dsbuilder.ds.themes.domain.colortokens.ColorValueShape
import com.dsbuilder.ds.themes.domain.colortokens.WebGradientGrammar
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.flywaydb.core.Flyway
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.Connection
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * V34: ссылки прежнего генератора с прозрачностью `[1.2]`/`[1.3]` становятся `[0.2]`/`[0.28]`, стопы web-значений
 * `rgb()`/`rgba()` — HEX с округлением альфы по правилам JavaScript; прежние значения сохраняются в
 * `v34_legacy_theme_value_backup`, триггер `token_value_revisions_touch_draft` снова включён, временных функций нет.
 * Неизвестная прозрачность больше 1 и непереводимый `rgb()` останавливают миграцию без изменений.
 */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class LegacyThemeTokenValuesMigrationPostgresIntegrationTest {
    @Test
    fun `legacy opacity and rgb stops are fixed in revisions and creation baselines`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.start()
            flyway(postgres, "33").migrate()
            val seeded = connection(postgres).use { connection ->
                connection.createStatement().use { it.execute("SET session_replication_role = replica") }
                val revisions = (
                    CHANGED + UNCHANGED.map { (platform, value) -> Triple(platform, value, value) } +
                        REAL_WEB_GRADIENTS.map { Triple(ThemeTokenPlatform.WEB, it, null) }
                    )
                    .map { (platform, before, after) ->
                        Seeded(insertRevision(connection, platform, before), platform, before, after)
                    }
                val baselineVersion = UUID.randomUUID()
                val baseline = insertBaseline(connection, baselineVersion, BASELINE_BEFORE)
                Triple(revisions, baselineVersion, baseline)
            }
            val (revisions, baselineVersion, baselineValueId) = seeded

            assertEquals(1, flyway(postgres, "34").migrate().migrationsExecuted)

            connection(postgres).use { connection ->
                revisions.forEach { row ->
                    val actual = revisionValue(connection, row.id)
                    if (row.expected != null) {
                        assertEquals(Json.parseToJsonElement(row.expected), actual, "${row.platform} ${row.id}")
                    }
                    assertPassesWriteRules(row.platform, actual)
                }
                revisions.filter { it.before != it.expected }.forEach { row ->
                    assertEquals(
                        1,
                        count(
                            connection,
                            "SELECT count(*) FROM v34_legacy_theme_value_backup backup " +
                                "JOIN token_value_revisions revision ON revision.id = backup.row_id " +
                                "WHERE backup.source_table = 'token_value_revisions' AND backup.row_id = '${row.id}' " +
                                "AND backup.design_system_version_id = revision.design_system_version_id " +
                                "AND backup.previous_value = '${row.before.replace("'", "''")}'::jsonb",
                        ),
                        "backup ${row.before}",
                    )
                }
                assertEquals(
                    Json.parseToJsonElement(BASELINE_AFTER),
                    baselineValue(connection, baselineVersion, baselineValueId),
                )
                assertEquals(
                    CHANGED.size + REAL_WEB_GRADIENTS.size,
                    count(
                        connection,
                        "SELECT count(*) FROM v34_legacy_theme_value_backup " +
                            "WHERE source_table = 'token_value_revisions'",
                    ),
                )
                assertEquals(
                    1,
                    count(
                        connection,
                        "SELECT count(*) FROM v34_legacy_theme_value_backup " +
                            "WHERE source_table = 'token_value_creation_baselines' " +
                            "AND row_id = '$baselineValueId' AND design_system_version_id = '$baselineVersion' " +
                            "AND previous_value = '$BASELINE_BEFORE'::jsonb",
                    ),
                )
                assertEquals(
                    1,
                    count(
                        connection,
                        "SELECT count(*) FROM pg_trigger WHERE tgname = 'token_value_revisions_touch_draft' " +
                            "AND tgenabled = 'O'",
                    ),
                )
                assertEquals(0, count(connection, "SELECT count(*) FROM pg_proc WHERE proname LIKE 'v34\\_%'"))
            }
        }
    }

    @Test
    fun `unknown opacity above one and untranslatable rgb stop the migration without changes`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.start()
            flyway(postgres, "33").migrate()
            val fixable = connection(postgres).use { connection ->
                connection.createStatement().use { it.execute("SET session_replication_role = replica") }
                insertRevision(connection, ThemeTokenPlatform.WEB, "\"[general.gray.900][1.2]\"")
            }

            REJECTED.forEach { (platform, value, reason) ->
                val rejected = connection(postgres).use { connection ->
                    connection.createStatement().use { it.execute("SET session_replication_role = replica") }
                    insertRevision(connection, platform, value)
                }

                val failure = assertFails("$platform $value") { flyway(postgres, "34").migrate() }
                val messages = generateSequence(failure) { it.cause }.mapNotNull { it.message }.joinToString(" | ")
                assertTrue(messages.contains("V34: $reason"), messages)

                connection(postgres).use { connection ->
                    assertEquals(Json.parseToJsonElement(value), revisionValue(connection, rejected), value)
                    assertEquals(
                        Json.parseToJsonElement("\"[general.gray.900][1.2]\""),
                        revisionValue(connection, fixable),
                    )
                    assertEquals(
                        0,
                        count(
                            connection,
                            "SELECT count(*) FROM pg_tables WHERE tablename = 'v34_legacy_theme_value_backup'",
                        ),
                    )
                    connection.createStatement().use { it.execute("SET session_replication_role = replica") }
                    connection.prepareStatement("DELETE FROM token_value_revisions WHERE id = ?").use { statement ->
                        statement.setObject(1, rejected)
                        statement.executeUpdate()
                    }
                }
            }
        }
    }

    private data class Seeded(
        val id: UUID,
        val platform: ThemeTokenPlatform,
        val before: String,
        val expected: String?,
    )

    /** Исправленное значение проходит проверку записи: цвет или градиент, каждый web-слой разбирается грамматикой. */
    private fun assertPassesWriteRules(platform: ThemeTokenPlatform, value: JsonElement) {
        if (value is JsonPrimitive && !value.isString) return
        if (platform == ThemeTokenPlatform.WEB) {
            assertFalse(value.toString().contains("rgb", ignoreCase = true), value.toString())
            (value as? JsonArray)?.map { (it as JsonPrimitive).content }
                ?.filter(WebGradientGrammar::isFunction)
                ?.forEach { assertNotNull(WebGradientGrammar.parse(it), it) }
        }
        if (value.toString().contains("][")) {
            val kind = ColorValueShape.kind(platform, value)
            assertTrue(kind == ColorValueKind.COLOR || kind == ColorValueKind.GRADIENT, "$platform $value")
        }
        if (platform == ThemeTokenPlatform.WEB && value.toString().contains("gradient(")) {
            assertEquals(ColorValueKind.GRADIENT, ColorValueShape.kind(platform, value), value.toString())
        }
    }

    /** Значение темы и его редакция в обход внешних ключей и триггеров: миграции важны платформа и `value`. */
    private fun insertRevision(connection: Connection, platform: ThemeTokenPlatform, value: String): UUID {
        val tokenValueId = insertTokenValue(connection, platform)
        val id = UUID.randomUUID()
        connection.prepareStatement(
            "INSERT INTO token_value_revisions (id, token_value_id, design_system_id, design_system_version_id, " +
                "version_sequence_number, value) VALUES (?, ?, gen_random_uuid(), gen_random_uuid(), 0, ?::jsonb)",
        ).use { statement ->
            statement.setObject(1, id)
            statement.setObject(2, tokenValueId)
            statement.setString(3, value)
            statement.executeUpdate()
        }
        return id
    }

    private fun insertBaseline(connection: Connection, versionId: UUID, value: String): UUID {
        val tokenValueId = insertTokenValue(connection, ThemeTokenPlatform.WEB)
        connection.prepareStatement(
            "INSERT INTO token_value_creation_baselines (design_system_version_id, token_value_id, design_system_id, " +
                "value) VALUES (?, ?, gen_random_uuid(), ?::jsonb)",
        ).use { statement ->
            statement.setObject(1, versionId)
            statement.setObject(2, tokenValueId)
            statement.setString(3, value)
            statement.executeUpdate()
        }
        return tokenValueId
    }

    private fun insertTokenValue(connection: Connection, platform: ThemeTokenPlatform): UUID {
        val id = UUID.randomUUID()
        connection.prepareStatement(
            "INSERT INTO token_values (id, token_id, tenant_id, design_system_id, platform) " +
                "VALUES (?, gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), ?::platform)",
        ).use { statement ->
            statement.setObject(1, id)
            statement.setString(2, platform.wireValue)
            statement.executeUpdate()
        }
        return id
    }

    private fun revisionValue(connection: Connection, id: UUID): JsonElement =
        json(connection, "SELECT value::text FROM token_value_revisions WHERE id = ?", id)

    private fun baselineValue(connection: Connection, versionId: UUID, tokenValueId: UUID): JsonElement =
        json(
            connection,
            "SELECT value::text FROM token_value_creation_baselines " +
                "WHERE design_system_version_id = ? AND token_value_id = ?",
            versionId,
            tokenValueId,
        )

    private fun json(connection: Connection, sql: String, vararg ids: UUID): JsonElement =
        connection.prepareStatement(sql).use { statement ->
            ids.forEachIndexed { index, id -> statement.setObject(index + 1, id) }
            statement.executeQuery().use { result ->
                check(result.next())
                Json.parseToJsonElement(result.getString(1))
            }
        }

    private fun count(connection: Connection, sql: String): Int =
        connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { result ->
                check(result.next())
                result.getInt(1)
            }
        }

    private fun flyway(postgres: PostgreSQLContainer<Nothing>, target: String) = Flyway.configure()
        .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        .locations("classpath:dsbuilder/ds/db/migration").target(target).load()

    private fun connection(postgres: PostgreSQLContainer<Nothing>): Connection =
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)

    private companion object {
        val WEB = ThemeTokenPlatform.WEB
        val IOS = ThemeTokenPlatform.IOS
        val ANDROID = ThemeTokenPlatform.ANDROID

        /** Платформа, значение до миграции и после; первые образцы — значения со стенда. */
        val CHANGED = listOf(
            Triple(WEB, "\"[general.gray.900][1.2]\"", "\"[general.gray.900][0.2]\""),
            Triple(WEB, "[\"[general.coral.400][1.3]\"]", "[\"[general.coral.400][0.28]\"]"),
            Triple(IOS, "[\"[general.gray.50][1.3]\"]", "[\"[general.gray.50][0.28]\"]"),
            Triple(
                ANDROID,
                "[{\"kind\": \"linear\", \"angle\": 90, \"colors\": [\"[general.red.500][1.2]\", \"#FFFFFF\"], " +
                    "\"locations\": [0, 1]}]",
                "[{\"kind\": \"linear\", \"angle\": 90, \"colors\": [\"[general.red.500][0.2]\", \"#FFFFFF\"], " +
                    "\"locations\": [0, 1]}]",
            ),
            Triple(
                WEB,
                "[\"linear-gradient(135.00deg, rgb(193, 234, 207) 0%, rgb(160, 222, 207) 100%)\"]",
                "[\"linear-gradient(135.00deg, #C1EACF 0%, #A0DECF 100%)\"]",
            ),
            Triple(
                WEB,
                "[\"linear-gradient(180.00deg, rgb(255, 255, 255) 0%, rgba(255, 255, 255, 0) 100%)\"]",
                "[\"linear-gradient(180.00deg, #FFFFFF 0%, #FFFFFF00 100%)\"]",
            ),
            Triple(
                WEB,
                "[\"linear-gradient(135.00deg, rgb(3, 67, 37) 0.0%, rgba(1, 24, 21, 0.98) 100.0%)\"]",
                "[\"linear-gradient(135.00deg, #034325 0.0%, #011815FA 100.0%)\"]",
            ),
            Triple(
                WEB,
                "[\"linear-gradient(180.00deg, rgb(129, 211, 192)  0.0%, rgb(29, 145, 88) 100.0%)\"]",
                "[\"linear-gradient(180.00deg, #81D3C0  0.0%, #1D9158 100.0%)\"]",
            ),
            // Половина при округлении: 0.3 * 255 = 76.5 → 77 (0x4D), как Math.round в браузере.
            Triple(
                WEB,
                "[\"linear-gradient(90deg, rgba(8, 8, 8, 0.3) 0%, rgba(8, 8, 8, 1) 50%, rgb(8, 8, 8) 100%)\"]",
                "[\"linear-gradient(90deg, #0808084D 0%, #080808FF 50%, #080808 100%)\"]",
            ),
            Triple(
                WEB,
                "[\"linear-gradient(90deg, [general.gray.900][1.3] 0%, rgba(8, 8, 8, 0.8) 100%)\", \"#FFFFFF\"]",
                "[\"linear-gradient(90deg, [general.gray.900][0.28] 0%, #080808CC 100%)\", \"#FFFFFF\"]",
            ),
        )

        val UNCHANGED = listOf(
            WEB to "\"[general.gray.900][1]\"",
            WEB to "\"[general.gray.900][1.0]\"",
            WEB to "\"[general.gray.900][1.00]\"",
            WEB to "\"[general.gray.900][0.2]\"",
            WEB to "\"[general.gray.900]\"",
            WEB to "\"#F9F9F9\"",
            WEB to "[\"linear-gradient(90deg, #080808 0%, [general.gray.900][0.28] 100%)\"]",
            // rgb() переводится только в web-значениях.
            IOS to "[\"rgb(1, 2, 3)\"]",
            ANDROID to "[{\"kind\": \"color\", \"background\": \"rgba(1, 2, 3, 0.5)\"}]",
        )

        /** Различные web-градиенты со стенда: после миграции каждый слой разбирается грамматикой. */
        val REAL_WEB_GRADIENTS = listOf(
            "linear-gradient(0deg, rgba(249, 249, 249, 0.00) 0%, rgba(249, 249, 249, 0.01) 0.77%, " +
                "rgba(249, 249, 249, 0.04) 1.54%, rgba(249, 249, 249, 0.08) 2.31%, rgba(249, 249, 249, 0.15) 3.08%, " +
                "rgba(249, 249, 249, 0.23) 3.86%, rgba(249, 249, 249, 0.33) 4.63%, rgba(249, 249, 249, 0.44) 5.4%, " +
                "rgba(249, 249, 249, 0.56) 6.17%, rgba(249, 249, 249, 0.67) 6.94%, rgba(249, 249, 249, 0.77) 7.71%, " +
                "rgba(249, 249, 249, 0.85) 8.48%, rgba(249, 249, 249, 0.92) 9.25%, rgba(249, 249, 249, 0.96) 10.02%, " +
                "rgba(249, 249, 249, 0.99) 10.8%, #F9F9F9 11.57%)",
            "linear-gradient(135.00deg, rgb(179, 49, 208) 8.0%, rgb(109, 78, 223) 56.0%, rgb(31, 185, 224) 100.0%)",
            "linear-gradient(135.00deg, rgb(255, 255, 255) 0%, rgba(255, 255, 255, 0.16) 36.746%, " +
                "rgba(255, 255, 255, 0.16) 66.734%, rgba(255, 255, 255, 0.8) 100%)",
            "linear-gradient(270.00deg, rgba(8, 8, 8, 0.06) 0.0%, rgba(8, 8, 8, 0.05) 10.0%, " +
                "rgba(8, 8, 8, 0.04) 20.0%, rgba(8, 8, 8, 0.03) 25.0%, rgba(8, 8, 8, 0.02) 30.0%, " +
                "rgba(8, 8, 8, 0.01) 40.0%, rgba(8, 8, 8, 0) 50.0%, rgba(8, 8, 8, 0.01) 60.0%, " +
                "rgba(8, 8, 8, 0.02) 70.0%, rgba(8, 8, 8, 0.03) 75.0%, rgba(8, 8, 8, 0.04) 80.0%, " +
                "rgba(8, 8, 8, 0.05) 90.0%, rgba(8, 8, 8, 0.06) 100.0%)",
            "linear-gradient(90deg, rgba(255, 255, 255, 0.36) 0%, rgba(255, 255, 255, 0.32) 6.25%, " +
                "rgba(255, 255, 255, 0.20) 12.5%, rgba(255, 255, 255, 0.04) 25%, rgba(255, 255, 255, 0.20) 37.5%, " +
                "rgba(255, 255, 255, 0.32) 43.75%, rgba(255, 255, 255, 0.36) 50%, rgba(255, 255, 255, 0.08) 56.25%, " +
                "rgba(255, 255, 255, 0.20) 62.5%, rgba(255, 255, 255, 0.04) 75%, rgba(255, 255, 255, 0.20) 87.5%, " +
                "rgba(255, 255, 255, 0.32) 93.75%, rgba(255, 255, 255, 0.36) 100%)",
        ).map { "[${Json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(it))}]" }

        const val BASELINE_BEFORE = "[\"linear-gradient(0deg, rgba(8, 8, 8, 0.5) 0%, [general.gray.900][1.2] 100%)\"]"
        const val BASELINE_AFTER = "[\"linear-gradient(0deg, #08080880 0%, [general.gray.900][0.2] 100%)\"]"

        /** Платформа, значение и начало текста ошибки миграции. */
        val REJECTED = listOf(
            Triple(WEB, "\"[general.gray.900][1.5]\"", "неизвестная прозрачность"),
            Triple(IOS, "[\"[general.gray.900][1.20]\"]", "неизвестная прозрачность"),
            Triple(WEB, "[\"linear-gradient(90deg, rgb(0 0 0 / 50%) 0%, #000000 100%)\"]", "rgb() не переведён"),
            Triple(WEB, "[\"linear-gradient(90deg, rgb(12.5, 0, 0) 0%, #000000 100%)\"]", "rgb() не переведён"),
            Triple(WEB, "[\"linear-gradient(90deg, rgb(300, 0, 0) 0%, #000000 100%)\"]", "канал 300 вне 0–255"),
            Triple(WEB, "[\"linear-gradient(90deg, rgba(0, 0, 0, 1.5) 0%, #000000 100%)\"]", "альфа 1.5 вне 0–1"),
        )
    }
}
