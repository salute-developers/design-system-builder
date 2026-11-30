package com.dsbuilder.ds.core.application

import java.util.UUID

/** Читает имена компонентов, ссылающихся на выбранные определения, на границе текущей транзакции. */
fun interface TokenComponentUsageReader {
    /** Учитывает ссылки по идентификатору и прежние цветовые свойства с текстовым именем определения. */
    suspend fun components(designSystemId: UUID, members: Map<String, UUID>): List<String>
}
