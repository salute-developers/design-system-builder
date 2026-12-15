package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.designsystems.domain.DesignDocument
import java.util.UUID

/** Хранилище исходника документа с транзакционным согласованием границы и редакции. */
interface DesignDocumentRepository {
    /** Читает документ на границе выбранного контекста без создания технических строк. */
    suspend fun read(context: DsRequestContext, designSystemId: UUID): DesignDocument?

    /** Под барьером публикации проверяет границу до создания либо возврата существующего текста. */
    suspend fun createFromTemplate(
        context: DsRequestContext,
        command: CreateDesignDocument,
    ): DsResult<DesignDocumentCreation>

    /** Проверяет токен заблокированной сущности до записи; конфликт не меняет предметных данных. */
    suspend fun save(context: DsRequestContext, command: SaveDesignDocument): DsResult<DesignDocument>

    /** Заполняет исходную границу внутри транзакции создания ДС и окна исходного наполнения. */
    suspend fun initializeBaseline(designSystemId: UUID, name: String)
}
