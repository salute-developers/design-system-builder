package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.core.application.ComposeSeedPage
import com.dsbuilder.ds.core.application.ComposeSeedRelease
import com.dsbuilder.ds.core.application.DesignSystemInitializationException
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import org.jetbrains.exposed.v1.core.IColumnType
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.core.UUIDColumnType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID

/** Поиск версий по неизменяемым координатам библиотеки и каналу регистрации. */
internal class RegisteredSeedReleases(
    private val library: String,
    private val platform: String,
    val channel: String,
) {
    private val scope = "FROM core_releases WHERE library_id = ? AND platform::text = ? AND channel = ? " +
        "AND pull_request_number IS NULL"
    private val parameters by lazy {
        listOf(library, platform, channel).map { TextColumnType() to it }
    }
    private val order = " ORDER BY created_at DESC, id ASC"

    fun pin(baseline: UUID, candidate: UUID?): ComposeSeedRelease {
        val release = selected(candidate)
        TransactionManager.current().exec(
            "INSERT INTO design_system_version_core_releases(version_id, platform, release_id, selection_mode) " +
                "VALUES (?, ?::component_platform, ?, 'pinned')",
            listOf(UUIDColumnType() to baseline, TextColumnType() to platform, UUIDColumnType() to release.id),
        )
        return release
    }

    private fun selected(id: UUID?): ComposeSeedRelease {
        val filter = if (id == null) "" else " AND id = ?"
        val args = parameters + listOfNotNull(id?.let { UUIDColumnType() to it })
        return TransactionManager.current().exec("SELECT id, version $scope$filter$order LIMIT 1", args) { rows ->
            if (rows.next()) ComposeSeedRelease(rows.getObject(1, UUID::class.java), rows.getString(2)) else null
        } ?: throw DesignSystemInitializationException(if (id == null) emptyChannel() else unavailable())
    }

    fun page(after: UUID?): DsResult<ComposeSeedPage> {
        val tx = TransactionManager.current()
        val args: MutableList<Pair<IColumnType<*>, Any?>> = parameters.toMutableList()
        val filter = if (after == null) {
            ""
        } else {
            val timestamp = tx.exec("SELECT created_at $scope AND id = ?", parameters + (UUIDColumnType() to after)) {
                if (it.next()) it.getString(1) else null
            } ?: return DsResult.Failure(unavailable())
            args += TextColumnType() to timestamp
            args += TextColumnType() to timestamp
            args += UUIDColumnType() to after
            " AND (created_at < ?::timestamp OR (created_at = ?::timestamp AND id > ?))"
        }
        val rows = tx.exec("SELECT id, version $scope$filter$order LIMIT 2", args) { result ->
            buildList {
                while (result.next()) {
                    add(ComposeSeedRelease(result.getObject(1, UUID::class.java), result.getString(2)))
                }
            }
        }.orEmpty()
        if (after == null && rows.isEmpty()) return DsResult.Failure(emptyChannel())
        val next = if (rows.size > 1) rows.first().id else null
        return DsResult.Success(ComposeSeedPage(channel, rows.take(1), next))
    }

    private fun emptyChannel() = DsFailure.Conflict(
        "${platform.uppercase()}_SEED_CORE_UNAVAILABLE",
        message = "В канале $channel отсутствует $library. Попросите администратора зарегистрировать релиз.",
    )
    private fun unavailable() = DsFailure.Conflict(
        "${platform.uppercase()}_SEED_RELEASE_UNAVAILABLE",
        message = "Выбранный релиз недоступен в канале $channel. Обновите список версий.",
    )
}
