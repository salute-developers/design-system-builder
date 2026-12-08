package com.dsbuilder.ds.designsystems.domain

import com.dsbuilder.ds.core.domain.JournalMutationOrigin
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.util.UUID

/** Компактное действие вычисляемого журнала без прежних и новых предметных значений. */
data class JournalAction(
    /** Идентификатор пакета либо устойчивой самостоятельной строки. */
    val actionId: String,
    /** Принадлежность к атомарной пакетной команде. */
    val grouped: Boolean,
    /** Тип представительного участника для навигации и подписи. */
    val entityType: String,
    /** Предметный адрес представительного участника. */
    val entityId: UUID,
    /** Путь параметра самостоятельной строки, если запись делится по параметрам. */
    val path: String?,
    /** Источники всех видимых участников; одна группа учитывается в каждом из них. */
    val sources: Set<String>,
    /** Последний известный автор действия. */
    val actorId: String?,
    /** Время последнего изменения группы либо самостоятельного участника. */
    val changedAt: Instant,
    /** Вид изменения представительного участника. */
    val operation: ChangeOperation,
    /** Имена и предметные ссылки для подписи строки, без значений и конфигураций. */
    val subject: JsonObject,
    /** Короткое сравнение самостоятельной строки, вычисляемое после выбора страницы. */
    val preview: JournalPreview? = null,
    /** Пути отмены самостоятельного параметра; пустой набор требует отмены записи целиком. */
    val revertPaths: Set<String>? = null,
    /** Предметное название параметра редактора. */
    val parameterLabel: String? = null,
    /** Старая самостоятельная пара сущности и её подключения; новые пакеты определяются только их ID. */
    val relatedSubject: JournalRelatedSubject? = null,
    /** Явные исходные поля команды; пустой список означает неизвестное происхождение. */
    val origins: List<JournalMutationOrigin> = emptyList(),
)
