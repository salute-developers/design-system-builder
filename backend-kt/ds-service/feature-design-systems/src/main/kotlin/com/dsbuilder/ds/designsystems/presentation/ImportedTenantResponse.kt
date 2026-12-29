package com.dsbuilder.ds.designsystems.presentation

import kotlinx.serialization.Serializable

/** Созданная импортом тема. */
@Serializable
data class ImportedTenantResponse(
    /** UUID темы. */
    val id: String,
    /** Имя темы. */
    val name: String,
)
