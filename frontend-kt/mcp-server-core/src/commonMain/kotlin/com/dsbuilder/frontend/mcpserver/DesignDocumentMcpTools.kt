package com.dsbuilder.frontend.mcpserver

import com.dsbuilder.frontend.feature.docs.application.DesignDocumentCommand
import com.dsbuilder.frontend.feature.docs.application.DesignDocumentResult
import com.dsbuilder.frontend.feature.docs.application.DesignDocumentUseCases
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal fun designDocumentMcpDefinitions(): List<McpToolDefinition> {
    val context = mapOf(
        "designSystem" to editorString(description = "Ссылка dsbuilder:// на ДС без обязательной темы или платформы."),
    )
    val read = context + mapOf("version" to editorString(), "versionId" to editorString())
    val write = context + mapOf(
        "version" to editorString(
            description = "Для записи допустим только draft; публикация вернёт READ_ONLY_VERSION.",
        ),
        "idempotencyKey" to editorString(
            true, description = "Прежний ключ и тело для сетевого повтора; новый ключ после конфликта.",
        ),
    )
    val conflict = " При конфликте перечитайте документ, проверьте его идентичность и границу, " +
        "сравните исходный, локальный и серверный тексты и явно повторите условную запись. " +
        "Перенос в новый черновик требует решения пользователя; скрытого слияния нет."
    return listOf(
        McpToolDefinition("design_document_get", "Прочитать исходный design.md черновика или публикации.", read),
        McpToolDefinition(
            "design_document_create",
            "Создать design.md из шаблона без перезаписи существующего текста." + conflict,
            write + (
                "expectedDraftId" to editorString(
                    true, description = "Идентификатор ожидаемого черновика из списка версий ДС.",
                )
                ),
            readOnly = false,
        ),
        McpToolDefinition(
            "design_document_update",
            "Сохранить полный снимок Markdown с токеном прочитанной основы." + conflict,
            write + mapOf("content" to editorString(true), "editToken" to editorString(true)),
            readOnly = false,
        ),
    )
}

/** Проверяет закрытые схемы и передаёт типизированные операции общим клиентским сценариям. */
internal class DesignDocumentMcpTools(
    private val useCases: DesignDocumentUseCases?,
    private val context: McpReadToolContext,
) {
    private val definitions = designDocumentMcpDefinitions().associateBy { it.name }

    private fun inputError(arguments: JsonObject, definition: McpToolDefinition): String? {
        val invalid = inputObjectError(arguments, definition.inputSchema)
        val requiredBlank = definition.inputSchema.filter { it.value.required && it.key != "content" }
            .keys.firstOrNull { arguments.text(it).isNullOrBlank() }
        return invalid ?: requiredBlank?.let { "Нужно непустое поле $it." }
    }

    suspend fun call(name: String, arguments: JsonObject): McpToolResult {
        val definition = definitions.getValue(name)
        val invalid = inputError(arguments, definition)
        if (invalid != null) return context.invalidArgument(invalid)
        val feature = useCases ?: return context.backendReaderUnavailable()
        val command = when (name) {
            "design_document_get" -> DesignDocumentCommand.Read(arguments.text("version"), arguments.text("versionId"))
            "design_document_create" -> DesignDocumentCommand.Create(
                arguments.text("expectedDraftId").orEmpty(),
                arguments.text("idempotencyKey").orEmpty(),
                arguments.text("version"),
            )
            else -> DesignDocumentCommand.Update(
                arguments.text("content").orEmpty(),
                arguments.text("editToken").orEmpty(),
                arguments.text("idempotencyKey").orEmpty(),
                arguments.text("version"),
            )
        }
        return when (val result = feature.execute(command, context.runtimeRequest(arguments))) {
            is DesignDocumentResult.Success -> context.success(result.body)
            is DesignDocumentResult.Failed -> McpToolResult(
                true,
                context.json.encodeToString(McpToolError(result.code, result.message, result.details)),
            )
        }
    }
}

private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
