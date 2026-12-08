package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.core.application.DesignSystemInitializationException
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.data.withCoreReadScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.core.UUIDColumnType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID

/** Закрепляет Web Core и проверяет полный пакет в транзакции создания ДС. */
internal class WebBaselineInitializer(
    private val styles: GeneratedDesignSystemComponentInitializer,
    private val releases: RegisteredSeedReleases,
) {
    suspend fun initialize(system: UUID, candidate: UUID?) {
        val release = releases.selected(candidate)
        val baseline = componentDraft(system)[ComponentVersionBoundariesTable.id]
        val tx = TransactionManager.current()
        tx.exec(
            "INSERT INTO design_system_version_core_releases(version_id, platform, release_id, selection_mode) " +
                "VALUES (?, 'web', ?, 'pinned')",
            listOf(UUIDColumnType() to baseline, UUIDColumnType() to release.id),
        )
        val diagnostic = withCoreReadScope(system, baseline) {
            styles.checkSeedTokens(system)
            firstTypeProblem(release.id)
                ?: styles.seedBaseline(system, saveDependencies = true).firstOrNull()?.let {
                    "В метаданных отсутствует $it"
                }
                ?: ExposedCompatibilityChecker().firstSeedProblem(system, baseline, "web")?.let { issue ->
                    val location = issue.location
                    val path = listOfNotNull(location.componentName, location.propertyName) + location.states
                    "${path.joinToString("/")} (${issue.code})"
                }
        }
        if (diagnostic != null) {
            throw DesignSystemInitializationException(
                DsFailure.Unprocessable(
                    "WEB_SEED_CORE_INCOMPATIBLE",
                    "Стартовые стили Web несовместимы с plasma-new-hope ${release.version} " +
                        "в канале ${releases.channel}. $diagnostic",
                    mapOf(
                        "version" to release.version,
                        "channel" to releases.channel,
                        "nextCursor" to release.id.toString(),
                    ),
                ),
            )
        }
    }

    private fun firstTypeProblem(release: UUID): String? = TransactionManager.current().exec(
        """SELECT c.name, expected.key, expected.value, p.type::text
            FROM jsonb_each(?::jsonb) component
            JOIN core_release_components c ON c.release_id=? AND c.name=component.key
            CROSS JOIN LATERAL jsonb_each_text(component.value) expected
            LEFT JOIN core_release_properties p ON p.component_id=c.component_id AND p.release_id=c.release_id
                AND p.name=expected.key
            WHERE expected.value IS DISTINCT FROM p.type::text ORDER BY c.name, expected.key LIMIT 1""",
        listOf(TextColumnType() to types, UUIDColumnType() to release),
    ) { row ->
        if (row.next()) {
            "${row.getString(
                1,
            )}.${row.getString(
                2,
            )}: ожидался тип ${row.getString(3)}, в релизе ${row.getString(4) ?: "свойство отсутствует"}"
        } else {
            null
        }
    }

    private companion object {
        val types: String by lazy {
            readWebSeed("web-seed-requirements.json") {
                Json.parseToJsonElement(it).jsonObject.getValue("properties").jsonObject.toString()
            }
        }
    }
}

/** Возвращает терминальную ошибку создания, если встроенный Web-пакет повреждён. */
internal fun <T> readWebSeed(name: String, decode: (String) -> T): T = try {
    val stream = requireNotNull(WebBaselineInitializer::class.java.getResourceAsStream("/dsbuilder/ds/seeds/$name"))
    stream.bufferedReader().use { decode(it.readText()) }
} catch (cause: java.io.IOException) {
    throw invalidWebSeed(name, cause)
} catch (cause: IllegalArgumentException) {
    throw invalidWebSeed(name, cause)
} catch (cause: NoSuchElementException) {
    throw invalidWebSeed(name, cause)
}

private fun invalidWebSeed(name: String, cause: Exception): DesignSystemInitializationException {
    org.slf4j.LoggerFactory.getLogger(WebBaselineInitializer::class.java).error("Invalid Web seed {}", name, cause)
    return DesignSystemInitializationException(
        DsFailure.Unprocessable(
            "WEB_SEED_INVALID",
            "Не удалось прочитать стартовый пакет Web ($name). Передайте сообщение администратору.",
        ),
    )
}
