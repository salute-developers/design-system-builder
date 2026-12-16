package com.dsbuilder.ds.components.domain

/** Данные нового билда до записи. */
data class NewPluginBuild(
    /** Идентификатор билда. */
    val buildId: String,
    /** Платформа билда. */
    val platform: String,
    /** Версия библиотеки платформы. */
    val libraryVersion: String,
    /** sha256 меты. */
    val metaSha256: String,
    /** Полный sha коммита. */
    val commit: String,
    /** Версия протокола. */
    val protocolVersion: Int,
    /** sha256 архива. */
    val zipSha256: String,
    /** Размер распакованного содержимого. */
    val sizeBytes: Long,
    /** Число файлов. */
    val fileCount: Int,
    /** Идентификатор опубликовавшего. */
    val publishedBy: String,
    /** Полные координаты Core, проверенные по manifest и исходной мете. */
    val coreRelease: com.dsbuilder.ds.core.domain.CoreReleaseRef,
    /** Физический каталог полной редакции файлов, независимый от логического build ID. */
    val storageKey: String = buildId,
    /** PR, из которого получена сборка для явного выбора. */
    val pullRequestNumber: Int? = null,
)
