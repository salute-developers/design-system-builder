package com.dsbuilder.ds.themes.application.palette

import com.dsbuilder.ds.core.domain.ProjectId
import com.dsbuilder.ds.themes.domain.palette.PaletteRampRef
import com.dsbuilder.ds.themes.domain.palette.TenantPaletteState
import com.dsbuilder.ds.themes.domain.palette.TokenReferenceRewrite
import java.util.UUID

/**
 * Хранилище палитры в памяти: одна тема со снимком [snapshot], записи и переписывания ссылок запоминаются;
 * [initialized] — снимок после `initialize` (тема без палитры получает её при первом обращении).
 */
internal class FakeTenantPaletteRepository(
    var snapshot: TenantPaletteSnapshot?,
    private val initialized: TenantPaletteSnapshot? = null,
) : TenantPaletteRepository {
    var snapshotReads: Int = 0
    var initializedTenant: UUID? = null
    var saved: TenantPaletteState? = null
    var rewrite: TokenReferenceRewrite? = null
    var resolveHex: ((Int) -> String?)? = null

    override suspend fun initialize(tenantId: UUID) {
        initializedTenant = tenantId
        initialized?.let { snapshot = it }
    }

    /** Последняя пара «исходная тема → копия», переданная в [copy]. */
    var copied: Pair<UUID, UUID>? = null

    /** Тема и палитра последнего вызова [initializeFrom]. */
    var archived: Pair<UUID, com.dsbuilder.ds.themes.domain.palette.ArchivedTenantPalette>? = null

    override suspend fun copy(sourceTenantId: UUID, targetTenantId: UUID) {
        copied = sourceTenantId to targetTenantId
    }

    override suspend fun initializeFrom(
        tenantId: UUID,
        palette: com.dsbuilder.ds.themes.domain.palette.ArchivedTenantPalette,
        tokenIds: Map<String, UUID>,
    ) {
        archived = tenantId to palette
    }

    override suspend fun template(tenantId: UUID): Map<PaletteRampRef, Map<Int, String>> =
        snapshot?.state?.template.orEmpty()

    override suspend fun lock(projectId: ProjectId, tenantId: UUID, editRevision: Int): TenantPaletteLock {
        // Как в базе: изменять можно только тему дизайн-системы своего проекта.
        snapshot?.takeIf { it.owned } ?: return TenantPaletteLock.NotFound
        return TenantPaletteLock.Locked
    }

    override suspend fun snapshot(
        projectId: ProjectId,
        tenantId: UUID,
        includeSubjectRevisions: Boolean,
    ): TenantPaletteSnapshot? {
        snapshotReads++
        return snapshot
    }

    override suspend fun save(tenantId: UUID, before: TenantPaletteState, state: TenantPaletteState) {
        saved = state
        snapshot = snapshot?.copy(state = state)
    }

    override suspend fun rewriteTokenReferences(
        tenantId: UUID,
        rewrite: TokenReferenceRewrite,
        resolveHex: (Int) -> String?,
    ): Int {
        this.rewrite = rewrite
        this.resolveHex = resolveHex
        return rewrite.tokenIds.size
    }
}
