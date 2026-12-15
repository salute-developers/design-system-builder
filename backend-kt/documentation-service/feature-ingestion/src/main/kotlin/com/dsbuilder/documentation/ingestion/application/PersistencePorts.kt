package com.dsbuilder.documentation.ingestion.application

import com.dsbuilder.documentation.ingestion.domain.DocumentationBundle
import com.dsbuilder.documentation.ingestion.domain.IngestionJob

/** Репозиторий metadata bundle. */
interface DocumentationBundleRepository {
    /** Под блокировкой архива возвращает существующую работу или резервирует один ключ для записи. */
    suspend fun prepare(projectId: String, sha256: String, proposed: AcceptanceResult.Accepted): UploadPlan

    /** Захватывает резерв в транзакции, которая записывает архив и создаёт metadata и job. */
    suspend fun takeReservation(projectId: String, sha256: String, ids: AcceptanceResult.Accepted): Boolean

    /** Создает metadata bundle в текущей транзакции. */
    suspend fun create(bundle: DocumentationBundle)

    /** Проверяет committed metadata отдельным чтением после неопределенного результата commit. */
    suspend fun exists(bundleId: String): Boolean
}

/** Репозиторий ingestion jobs. */
fun interface IngestionJobRepository {
    /** Создает ingestion job в текущей транзакции. */
    suspend fun create(job: IngestionJob)
}

/** Граница атомарной persistence-транзакции. */
interface TransactionManager {
    /** Выполняет блок в атомарной persistence-транзакции. */
    suspend fun <T> transaction(block: suspend () -> T): T
}

/** Решение о необходимости загрузки архива по зарезервированному идентификатору. */
data class UploadPlan(
    /** Идентификаторы для ответа клиенту. */ val ids: AcceptanceResult.Accepted,
    /** Требуется подтвердить запись исходного архива. */ val requiresUpload: Boolean,
)
