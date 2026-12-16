package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.ImportApiMeta
import com.dsbuilder.ds.components.domain.StateNames
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.core.UUIDColumnType
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID

/** Сохранение релиза выполняется в той же транзакции, что и аддитивное пополнение каталога. */
internal class ExposedCoreReleaseImport {
    /** Сериализует импорты одной платформы без блокировок ДС. */
    fun lock(platform: String) {
        lockCoreReleasePlatform(platform)
    }

    /** Существующий релиз вместе с точным сравнением исходника и нормализованного состава. */
    fun existing(command: ImportApiMeta, projection: String): Existing? {
        val ref = requireNotNull(command.coreRelease)
        return TransactionManager.current().exec(
            """
                SELECT id, meta_sha256 = ? AND source_meta = decode(?, 'base64') AND normalized_meta = ?::jsonb
                    AND channel = ? AND pull_request_number IS NOT DISTINCT FROM ?::integer AS
                matches
                FROM core_releases WHERE library_id = ? AND platform::text = ? AND version = ?
            """.trimIndent(),
            listOf(
                command.metaSha256,
                command.sourceMetaBase64,
                projection,
                command.channel,
                command.pullRequestNumber?.toString(),
                ref.libraryId,
                command.platform,
                ref.version,
            )
                .map { TextColumnType() to it },
        ) { rows ->
            if (rows.next()) Existing(rows.getObject("id", UUID::class.java), rows.getBoolean("matches")) else null
        }
    }

    /** Не позволяет двум разным библиотекам делить одно пространство имён платформы. */
    fun libraryMatches(command: ImportApiMeta): Boolean = TransactionManager.current().exec(
        "SELECT NOT EXISTS(SELECT 1 FROM core_releases WHERE platform::text = ? " +
            "AND provenance = 'imported' AND library_id <> ?)",
        listOf(TextColumnType() to command.platform, TextColumnType() to requireNotNull(command.coreRelease).libraryId),
    ) { rows -> rows.next() && rows.getBoolean(1) } ?: false

    /** Записывает новый состав без переключения ДС. */
    fun insert(command: ImportApiMeta, projection: String): UUID {
        val ref = requireNotNull(command.coreRelease)
        val id = UUID.randomUUID()
        TransactionManager.current().exec(
            """
                INSERT INTO core_releases(id, library_id, platform, version, source_meta, meta_sha256,
                normalized_meta, provenance, channel, created_at, pull_request_number)
                VALUES (?, ?, ?::component_platform, ?, decode(?, 'base64'), ?, ?::jsonb, 'imported', ?,
                        clock_timestamp(), ?::integer)
            """.trimIndent(),
            listOf(UUIDColumnType() to id) +
                listOf(
                    ref.libraryId,
                    command.platform,
                    ref.version,
                    command.sourceMetaBase64,
                    command.metaSha256,
                    projection,
                    command.channel,
                    command.pullRequestNumber?.toString(),
                )
                    .map { TextColumnType() to it },
        )
        insertProjection(id, command)
        if (command.pullRequestNumber == null) {
            advanceLatestCoreSelections(command.platform, requireNotNull(command.channel))
        }
        return id
    }

    private fun insertProjection(id: UUID, command: ImportApiMeta) {
        insertComponents(id)
        insertStates(id)
        if (command.pullRequestNumber != null) insertPreviewCommonStates(id, command.interactionStates.orEmpty())
        insertProperties(id)
        insertPlatformParams(id)
        insertStableDependencies(id)
        insertDependencies(id)
    }

    private fun insertPreviewCommonStates(id: UUID, names: List<String>) {
        if (names.isEmpty()) return
        val keys = names.mapTo(hashSetOf(), StateNames::canonical)
        val states = StableComponentStatesTable
        states.selectAll().where { states.componentId.isNull() and (states.previewOnly eq true) }
            .filter { StateNames.canonical(it[states.name]) in keys }
            .forEach { state ->
                TransactionManager.current().exec(
                    "INSERT INTO core_release_states(release_id, state_id, name) VALUES (?, ?, ?)",
                    listOf(
                        UUIDColumnType() to id,
                        UUIDColumnType() to state[states.id],
                        TextColumnType() to state[states.name],
                    ),
                )
            }
    }

    private fun insertComponents(id: UUID) {
        val tx = TransactionManager.current()
        val args = listOf(UUIDColumnType() to id)
        tx.exec(
            """
                INSERT INTO core_release_components
                SELECT r.id, c.id, item->>'name', item->>'description', item->'coreProps'
                FROM core_releases r CROSS JOIN LATERAL jsonb_array_elements(r.normalized_meta) item
                JOIN components c ON c.name = item->>'name' AND c.platform = r.platform WHERE r.id = ?
            """.trimIndent(),
            args,
        )
    }

    private fun insertProperties(id: UUID) {
        val tx = TransactionManager.current()
        val args = listOf(UUIDColumnType() to id)
        tx.exec(
            """
                INSERT INTO core_release_properties
                SELECT r.id, p.id, c.component_id, prop->>'name', (prop->>'type')::property_type,
                    prop->>'defaultValue', prop->>'description', prop->'componentTargets',
                    CASE WHEN r.pull_request_number IS NOT NULL AND prop->'stateSupport' IS NOT NULL
                        THEN (prop #>> '{stateSupport,combinations}')::boolean ELSE p.state_combinations END,
                    CASE WHEN r.pull_request_number IS NOT NULL THEN ARRAY(
                        SELECT DISTINCT matching.id
                        FROM (
                            SELECT value AS name FROM jsonb_array_elements_text(prop #> '{stateSupport,states}')
                            UNION ALL
                            SELECT inherited.name FROM property_supported_states support
                            JOIN states inherited ON inherited.id = support.state_id
                            WHERE support.property_id = p.id AND prop->'stateSupport' IS NULL
                        ) requested
                        JOIN LATERAL (
                            SELECT state.id FROM states state
                            WHERE regexp_replace(lower(state.name), '[^[:alnum:]]', '', 'g') =
                                  regexp_replace(lower(requested.name), '[^[:alnum:]]', '', 'g')
                              AND ((state.component_id IS NULL AND NOT state.preview_only) OR EXISTS (
                                SELECT 1 FROM core_release_states visible
                                WHERE visible.release_id = r.id AND visible.state_id = state.id
                                  AND (visible.component_id IS NULL OR visible.component_id = c.component_id)
                              ))
                            ORDER BY state.component_id NULLS FIRST, state.created_at, state.id LIMIT 1
                        ) matching ON true
                    ) ELSE ARRAY(SELECT state_id FROM property_supported_states WHERE property_id = p.id) END,
                    CASE WHEN prop->'values' IS NOT NULL THEN ARRAY(
                        SELECT v FROM jsonb_array_elements_text(prop->'values') WITH ORDINALITY e(v, n) ORDER BY n
                    ) END
                FROM core_releases r CROSS JOIN LATERAL jsonb_array_elements(r.normalized_meta) item
                JOIN core_release_components c ON c.release_id = r.id AND c.name = item->>'name'
                CROSS JOIN LATERAL jsonb_array_elements(item->'properties') prop
                JOIN properties p ON p.component_id = c.component_id AND p.name = prop->>'name' WHERE r.id = ?
            """.trimIndent(),
            args,
        )
    }

    private fun insertStates(id: UUID) {
        val tx = TransactionManager.current()
        val args = listOf(UUIDColumnType() to id)
        tx.exec(
            """
                INSERT INTO core_release_states
                SELECT r.id, s.id, c.component_id, state, NULL
                FROM core_releases r CROSS JOIN LATERAL jsonb_array_elements(r.normalized_meta) item
                JOIN core_release_components c ON c.release_id = r.id AND c.name = item->>'name'
                CROSS JOIN LATERAL jsonb_array_elements_text(item->'states') state
                JOIN states s ON s.component_id = c.component_id AND s.name = state WHERE r.id = ?
            """.trimIndent(),
            args,
        )
    }

    private fun insertPlatformParams(id: UUID) {
        val tx = TransactionManager.current()
        val args = listOf(UUIDColumnType() to id)
        tx.exec(
            """
                INSERT INTO core_release_platform_params
                SELECT r.id, a.id, p.property_id, alias->>'name',
                    CASE WHEN alias->>'deprecation' = 'unknown' THEN a.deprecated ELSE alias->>'deprecation' =
                    'deprecated' END,
                    CASE WHEN alias->>'deprecation' = 'unknown' THEN a.deprecated_message ELSE alias->>'message' END
                FROM core_releases r CROSS JOIN LATERAL jsonb_array_elements(r.normalized_meta) item
                JOIN core_release_components c ON c.release_id = r.id AND c.name = item->>'name'
                CROSS JOIN LATERAL jsonb_array_elements(item->'properties') prop
                JOIN core_release_properties p ON p.release_id = r.id AND p.component_id = c.component_id AND p.name
                = prop->>'name'
                CROSS JOIN LATERAL jsonb_array_elements(prop->'aliases') alias
                JOIN property_platform_params a ON a.property_id = p.property_id AND a.platform = r.platform AND
                a.name = alias->>'name'
                WHERE r.id = ?
            """.trimIndent(),
            args,
        )
    }

    private fun insertStableDependencies(id: UUID) {
        val tx = TransactionManager.current()
        val args = listOf(UUIDColumnType() to id)
        tx.exec(
            """
                INSERT INTO component_deps(parent_id, child_id, type, "order")
                SELECT p.component_id, c.component_id, 'compose', (dep->>'order')::integer
                FROM core_releases r CROSS JOIN LATERAL jsonb_array_elements(r.normalized_meta) item
                JOIN core_release_components p ON p.release_id = r.id AND p.name = item->>'name'
                CROSS JOIN LATERAL jsonb_array_elements(item->'dependencies') dep
                JOIN core_release_components c ON c.release_id = r.id AND c.name = dep->>'component'
                WHERE r.id = ? ON CONFLICT DO NOTHING
            """.trimIndent(),
            args,
        )
    }

    private fun insertDependencies(id: UUID) {
        val tx = TransactionManager.current()
        val args = listOf(UUIDColumnType() to id)
        tx.exec(
            """
                INSERT INTO core_release_component_dependencies
                SELECT r.id, d.id, p.component_id, c.component_id, 'compose', (dep->>'order')::integer
                FROM core_releases r CROSS JOIN LATERAL jsonb_array_elements(r.normalized_meta) item
                JOIN core_release_components p ON p.release_id = r.id AND p.name = item->>'name'
                CROSS JOIN LATERAL jsonb_array_elements(item->'dependencies') dep
                JOIN core_release_components c ON c.release_id = r.id AND c.name = dep->>'component'
                JOIN component_deps d ON d.parent_id = p.component_id AND d.child_id = c.component_id
                WHERE r.id = ?
            """.trimIndent(),
            args,
        )
    }

    /** Результат сравнения с уже зарегистрированным релизом. */
    data class Existing(val id: UUID, val matches: Boolean)
}
