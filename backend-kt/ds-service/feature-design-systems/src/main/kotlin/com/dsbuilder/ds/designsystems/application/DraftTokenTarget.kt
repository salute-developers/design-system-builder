package com.dsbuilder.ds.designsystems.application

/** Цель сброса инспектора, включая удалённые значения и определения. */
data class DraftTokenTarget(
    /** Адрес и ожидаемая редакция. */
    val target: DraftAddressTarget,
    /** Создание, изменение или удаление. */
    val operation: String,
    /** Пакетное действие, которое требуется отменить целиком. */
    val actionId: String? = null,
    /** Отпечаток полной группы, только если все её адреса входят в выбранную область токенов. */
    val actionFingerprint: String? = null,
)
