package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.core.application.ComposeSeedCatalog
import com.dsbuilder.ds.core.application.ComposeSeedPage
import com.dsbuilder.ds.core.application.ComposeSeedRelease
import com.dsbuilder.ds.core.application.DesignSystemInitializationException
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.core.UUIDColumnType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID

/** Ограничивает выбор библиотекой, платформой и каналом даже при явном UUID. */
internal class ExposedComposeSeedCatalog(
    val channel: String,
    val seed: ComposeComponentSeedResource,
) : ComposeSeedCatalog {
    private val scope = "FROM core_releases WHERE library_id = ? AND platform::text = ? AND channel = ?"
    private val parameters by lazy {
        val core = seed.contents.core
        listOf(core.getValue("libraryId"), core.getValue("platform"), channel).map { TextColumnType() to it }
    }
    private val order = " ORDER BY created_at DESC, id ASC"

    fun selected(id: UUID?): ComposeSeedRelease {
        val filter = if (id == null) "" else " AND id = ?"
        val args = parameters + listOfNotNull(id?.let { UUIDColumnType() to it })
        return TransactionManager.current().exec("SELECT id, version $scope$filter$order LIMIT 1", args) { rows ->
            if (rows.next()) ComposeSeedRelease(rows.getObject(1, UUID::class.java), rows.getString(2)) else null
        } ?: throw DesignSystemInitializationException(if (id == null) emptyChannel() else unavailable())
    }

    override fun awaitCreationSlot() {
        TransactionManager.current().exec(
            "SELECT pg_advisory_xact_lock(hashtextextended('ds-builder:compose-create', 0))",
        ) {}
    }

    override fun tryStartProbe(): Boolean = TransactionManager.current().exec(
        "SELECT pg_try_advisory_xact_lock(hashtextextended('ds-builder:compose-seed-probe', 0))",
    ) { rows -> rows.next() && rows.getBoolean(1) } == true

    fun forChannel(saved: String?) = if (saved == null || saved == channel) {
        this
    } else {
        ExposedComposeSeedCatalog(
            saved,
            seed,
        )
    }

    override fun page(after: UUID?, channel: String?): DsResult<ComposeSeedPage> = try {
        forChannel(channel).readPage(after)
    } catch (error: DesignSystemInitializationException) {
        DsResult.Failure(error.failure)
    }

    private fun readPage(after: UUID?): DsResult<ComposeSeedPage> {
        val tx = TransactionManager.current()
        val timestamp = after?.let {
            tx.exec("SELECT created_at $scope AND id = ?", parameters + (UUIDColumnType() to it)) { rows ->
                if (rows.next()) rows.getString(1) else null
            } ?: return DsResult.Failure(unavailable())
        }
        val filter = if (after == null) {
            ""
        } else {
            " AND (created_at < ?::timestamp OR (created_at = ?::timestamp AND id > ?))"
        }
        val args = if (after == null) {
            parameters
        } else {
            parameters + listOf(
                TextColumnType() to timestamp, TextColumnType() to timestamp, UUIDColumnType() to after,
            )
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
        "COMPOSE_SEED_CORE_UNAVAILABLE",
        message = "В канале $channel отсутствует uikit-compose. Попросите администратора зарегистрировать релиз.",
    )
    private fun unavailable() = DsFailure.Conflict(
        "COMPOSE_SEED_RELEASE_UNAVAILABLE",
        message = "Выбранный релиз недоступен в канале $channel. Обновите список версий.",
    )
}
