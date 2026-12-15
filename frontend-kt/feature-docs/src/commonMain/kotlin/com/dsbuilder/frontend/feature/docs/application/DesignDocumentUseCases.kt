package com.dsbuilder.frontend.feature.docs.application

import com.dsbuilder.frontend.core.application.RuntimeRequest
import com.dsbuilder.frontend.core.application.RuntimeRequestResolver
import com.dsbuilder.frontend.core.application.RuntimeResolution

/** Типизированная операция исходника документа без обязательной темы и платформы. */
public sealed interface DesignDocumentCommand {
    /** Явный селектор версии либо унаследованный контекст. */
    public val version: String?

    /** Чтение исходника черновика или публикации. */
    public data class Read(
        override val version: String? = null,
        /** Точная опубликованная граница вместо номера версии. */ val versionId: String? = null,
    ) : DesignDocumentCommand

    /** Создание по серверному шаблону в показанном черновике. */
    public data class Create(
        /** Идентификатор ожидаемого черновика. */
        val expectedDraftId: String,
        /** Ключ точного повтора исходного запроса. */
        val idempotencyKey: String,
        override val version: String? = null,
    ) : DesignDocumentCommand

    /** Условная запись полного отправленного снимка текста. */
    public data class Update(
        /** Отправленный снимок Markdown. */
        val content: String,
        /** Токен прочитанной основы. */
        val editToken: String,
        /** Ключ точного повтора исходного запроса. */
        val idempotencyKey: String,
        override val version: String? = null,
    ) : DesignDocumentCommand
}

/** Результат с сохранением серверных кодов конфликтов и неопределённого исхода. */
public sealed interface DesignDocumentResult {
    /** Проверенный JSON документа, содержащий исходный Markdown. */
    public data class Success(/** Исходное проверенное тело ответа. */ val body: String) : DesignDocumentResult

    /** Безопасная предметная ошибка; детали содержат только явно разрешённые поля. */
    public data class Failed(
        /** Стабильный машинный код ошибки. */
        val code: String,
        /** Безопасное сообщение. */
        val message: String,
        /** Разрешённые подробности, включая новый draftId. */
        val details: Map<String, String> = emptyMap(),
    ) : DesignDocumentResult
}

internal fun interface DesignDocumentRemoteSource {
    suspend fun execute(runtime: RuntimeResolution.Resolved, command: DesignDocumentCommand): DesignDocumentResult
}

/** Разрешает контекст ровно один раз и запрещает скрытый перенос записи из публикации в черновик. */
public class DesignDocumentUseCases internal constructor(
    private val resolver: RuntimeRequestResolver,
    private val remote: DesignDocumentRemoteSource,
) {
    /** Проверяет неизменяемую команду и делегирует единственный HTTP-запрос без скрытых повторов. */
    public suspend fun execute(
        command: DesignDocumentCommand,
        request: RuntimeRequest = RuntimeRequest(),
    ): DesignDocumentResult {
        val invalid = commandError(command)
        if (invalid != null) {
            val tooLarge = command is DesignDocumentCommand.Update &&
                command.content.encodeToByteArray().size > 262144
            val code = if (tooLarge) {
                "DOCUMENT_TOO_LARGE"
            } else {
                "VALIDATION_FAILED"
            }
            return DesignDocumentResult.Failed(code, invalid)
        }
        return when (val runtime = resolver.resolve(request)) {
            is RuntimeResolution.Failed -> DesignDocumentResult.Failed(runtime.code.name, runtime.message)
            is RuntimeResolution.Resolved -> {
                val version = command.version ?: runtime.context.selectedVersion ?: "draft"
                if (command !is DesignDocumentCommand.Read && version != "draft") {
                    DesignDocumentResult.Failed("READ_ONLY_VERSION", "Изменять можно только черновик.")
                } else {
                    remote.execute(runtime, command)
                }
            }
        }
    }
}

private fun commandError(command: DesignDocumentCommand): String? = when (command) {
    is DesignDocumentCommand.Read -> if (command.version != null && command.versionId != null) {
        "Укажите только один селектор версии."
    } else {
        null
    }
    is DesignDocumentCommand.Create -> keyError(command.idempotencyKey)
        ?: if (!documentUuid.matches(command.expectedDraftId)) "expectedDraftId должен быть UUID." else null
    is DesignDocumentCommand.Update -> updateError(command)
}

private fun keyError(key: String): String? =
    if (key.isBlank() || key.length > 255) "Нужен непустой ключ повторяемости до 255 символов." else null

private fun updateError(command: DesignDocumentCommand.Update): String? = keyError(command.idempotencyKey)
    ?: when {
        command.editToken.isBlank() -> "Нужен токен прочитанной редакции."
        command.content.encodeToByteArray().size > 262144 -> "Документ превышает 256 КиБ UTF-8."
        else -> null
    }

private val documentUuid = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
