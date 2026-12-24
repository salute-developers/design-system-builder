package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.SeedPlatforms
import java.util.UUID

/** Операция принадлежит инициатору и проекту; ключ однозначно задаёт тело команды. */
data class CreationOperation(
    /** Идентификатор для опроса состояния. */
    val id: UUID,
    /** Исходный проект. */
    val project: String,
    /** Инициатор операции. */
    val actor: String,
    /** Административная роль при отправке запроса. */
    val admin: Boolean,
    /** Ключ повторной отправки. */
    val key: String,
    /** Хеш исходной команды. */
    val hash: String,
    /** Сохранённые параметры создания. */
    val command: CreateDesignSystem,
    /** Канал при постановке в очередь. */
    val channel: String,
    /** Последний несовместимый кандидат. */
    val after: UUID?,
    /** Релиз, выбранный до начала текущего импорта. */
    val candidate: UUID?,
    /** Этап операции. */
    val state: String,
    /** HTTP-статус завершённой операции. */
    val status: Int?,
    /** Диагностика кандидата либо сериализованный результат. */
    val body: String?,
    /** Клиент исходного JWT для проверки эффективных клиентских ролей. */
    val oauthClient: String?,
    /** Канал Web и позиция подбора, сохраняемые между попытками. */
    val webChannel: String?,
    /** Web-релиз, сохранённый перед проверкой. */
    val webCandidate: UUID?,
    /** Последний несовместимый Web-релиз. */
    val webAfter: UUID?,
    /** Выбор пользователя на момент отправки команды. */
    val platforms: SeedPlatforms,
)
