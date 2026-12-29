package com.dsbuilder.ds.designsystems.application

import java.util.UUID

/** Созданная импортом тема. */
data class ImportedTenant(
    /** UUID темы. */
    val id: UUID,
    /** Имя темы. */
    val name: String,
)
