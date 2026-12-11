package com.dsbuilder.ds.designsystems.domain

import java.util.Base64
import java.util.UUID

/** Устойчивый адрес самостоятельной строки, разрешаемый без обхода остальных действий. */
internal data class JournalSubjectAddress(val entityType: String, val entityId: UUID, val path: String?) {
    fun actionId(): String {
        val raw = path.orEmpty().toByteArray(Charsets.UTF_8)
        return "s_${entityType}_${entityId}_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
    }

    companion object {
        fun parse(actionId: String): JournalSubjectAddress? = runCatching {
            require(actionId.startsWith("s_") && actionId.length <= 8192)
            val raw = actionId.drop(2).split('_', limit = 3)
            require(raw.size == 3 && raw[0].matches(Regex("[a-z][a-z-]+")))
            val path = String(Base64.getUrlDecoder().decode(raw[2]), Charsets.UTF_8).takeIf(String::isNotEmpty)
            JournalSubjectAddress(raw[0], UUID.fromString(raw[1]), path)
                .also { require(it.actionId() == actionId) }
        }.getOrNull()
    }
}
