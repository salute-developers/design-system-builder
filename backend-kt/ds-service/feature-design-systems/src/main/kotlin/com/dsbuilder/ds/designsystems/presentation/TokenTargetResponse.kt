package com.dsbuilder.ds.designsystems.presentation

import kotlinx.serialization.Serializable

/** Адресная цель с видом изменения для предметных ограничений инспектора. */
@Serializable
data class TokenTargetResponse(
    /** Предметный тип. */
    val entityType: String,
    /** Устойчивый ID. */
    val entityId: String,
    /** Редакция цели. */
    val expectedRevision: Long,
    /** Создание, изменение или удаление. */
    val operation: String,
    /** Непустой идентификатор требует общей команды отмены группы. */
    val actionId: String? = null,
    /** Отпечаток группы, отмена которой не выходит за выбранные токены и тему. */
    val actionFingerprint: String? = null,
)
