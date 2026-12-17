package com.dsbuilder.frontend.feature.docs.application

import com.dsbuilder.frontend.feature.docs.domain.ValidationError

/**
 * Command для команды `docs init`.
 *
 * @property targetDirectory директория, где создаётся структура docs/.
 */
public data class DocsInitCommand(
    public val targetDirectory: String,
)

/**
 * Результат команды `docs init`.
 */
public sealed interface DocsInitResult {
    /**
     * Структура создана.
     *
     * @property configPath путь созданного `structure.json`.
     */
    public data class Created(
        public val configPath: String,
    ) : DocsInitResult

    /**
     * Ошибка создания структуры.
     *
     * @property message user-facing ошибка.
     */
    public data class Failed(
        public val message: String,
    ) : DocsInitResult
}

/**
 * Command для команды `docs generate`.
 *
 * @property docsDir директория с результатом агрегатора; `null` — платформенный шаг и умолчание.
 * @property outputGzipPath путь к выходному gzip-архиву.
 * @property platform платформа документации; `null` — взять из project config.
 * @property aggregate запускать ли платформенную агрегацию перед сборкой пакета.
 * @property toolOverride путь платформенного инструмента из `--tool`.
 * @property designCoreDir каталог общего слоя документации дизайна.
 * @property designLayerDir каталог дополнений вертикали.
 * @property artifactVersion версия публикации для любой платформы; обязательна, если платформенный
 *   инструмент не записал её в `meta/platform-context.json`.
 */
public data class DocsGenerateCommand(
    public val docsDir: String? = null,
    public val outputGzipPath: String,
    public val platform: String? = null,
    public val aggregate: Boolean = true,
    public val toolOverride: String? = null,
    public val designCoreDir: String? = null,
    public val designLayerDir: String? = null,
    public val artifactVersion: String? = null,
)

/**
 * Результат команды `docs generate`.
 */
public sealed interface DocsGenerateResult {
    /**
     * Пакет собран.
     *
     * @property bundlePath путь к собранному tar.gz-архиву.
     * @property docsDir дерево документации, из которого собран пакет.
     * @property aggregatedBy toolchain, собравший дерево на этом запуске; `null` — дерево было готово заранее.
     */
    public data class Success(
        public val bundlePath: String,
        public val docsDir: String,
        public val aggregatedBy: String? = null,
    ) : DocsGenerateResult

    /**
     * Пакет не собран из-за ошибок валидации.
     *
     * @property errors список ошибок валидации.
     */
    public data class ValidationFailed(
        public val errors: List<ValidationError>,
    ) : DocsGenerateResult

    /**
     * Ошибка сборки.
     *
     * @property message user-facing ошибка.
     */
    public data class Failed(
        public val message: String,
    ) : DocsGenerateResult
}

/**
 * Command для команды `docs publish`.
 *
 * @property bundlePath путь к tar.gz-архиву пакета.
 * @property apiKeyOverride runtime override из `--api-key`.
 * @property apiUrlOverride runtime API URL override.
 * @property designSystemUri явная ссылка на дизайн-систему.
 * @property waitForResult ждать ли завершения обработки после приёма (`--no-wait` выключает).
 * @property waitTimeoutSeconds сколько ждать результата обработки.
 */
public data class DocsPublishCommand(
    public val bundlePath: String,
    public val apiKeyOverride: String?,
    public val apiUrlOverride: String?,
    public val designSystemUri: String? = null,
    public val waitForResult: Boolean = true,
    public val waitTimeoutSeconds: Long = DEFAULT_WAIT_TIMEOUT_SECONDS,
)

/** Время ожидания результата обработки по умолчанию. */
public const val DEFAULT_WAIT_TIMEOUT_SECONDS: Long = 600

/**
 * Результат команды `docs publish`.
 */
public sealed interface DocsPublishResult {
    /**
     * Публикация принята.
     *
     * @property bundleId идентификатор принятого пакета.
     * @property jobId идентификатор задачи обработки.
     * @property status статус приёмки.
     */
    public data class Accepted(
        public val bundleId: String,
        public val jobId: String,
        public val status: String,
    ) : DocsPublishResult

    /**
     * Документация обработана и опубликована.
     *
     * @property bundleId идентификатор принятого пакета.
     * @property jobId идентификатор задачи обработки.
     * @property publicationId активированная публикация.
     * @property warnings предупреждения обработки.
     */
    public data class Published(
        public val bundleId: String,
        public val jobId: String,
        public val publicationId: String?,
        public val warnings: List<DocsJobDiagnostic>,
    ) : DocsPublishResult

    /**
     * Обработка завершилась отказом.
     *
     * @property bundleId идентификатор принятого пакета.
     * @property jobId идентификатор задачи обработки.
     * @property failure код и сообщение отказа.
     * @property errors блокирующие диагностики.
     */
    public data class ProcessingFailed(
        public val bundleId: String,
        public val jobId: String,
        public val failure: DocsJobFailure?,
        public val errors: List<DocsJobDiagnostic>,
    ) : DocsPublishResult

    /**
     * Обработка не завершилась за время ожидания.
     *
     * @property bundleId идентификатор принятого пакета.
     * @property jobId идентификатор задачи обработки.
     * @property lastStatus последний прочитанный статус.
     * @property timeoutSeconds сколько ждали.
     */
    public data class StillProcessing(
        public val bundleId: String,
        public val jobId: String,
        public val lastStatus: String?,
        public val timeoutSeconds: Long,
    ) : DocsPublishResult

    /**
     * Пакет принят, но статус обработки прочитать нельзя (нет права чтения, сеть).
     *
     * @property bundleId идентификатор принятого пакета.
     * @property jobId идентификатор задачи обработки.
     * @property httpStatus HTTP-статус отказа или `null` при сетевой ошибке.
     */
    public data class StatusUnavailable(
        public val bundleId: String,
        public val jobId: String,
        public val httpStatus: Int?,
    ) : DocsPublishResult

    /**
     * Ошибка публикации.
     *
     * @property message user-facing ошибка.
     */
    public data class Failed(
        public val message: String,
    ) : DocsPublishResult
}

/**
 * Диагностика обработки документации.
 *
 * @property level `error` или `warning`.
 * @property code стабильный код.
 * @property message безопасное сообщение.
 * @property path путь внутри пакета.
 */
public data class DocsJobDiagnostic(
    public val level: String,
    public val code: String,
    public val message: String,
    public val path: String?,
)

/**
 * Отказ обработки документации.
 *
 * @property code стабильный код.
 * @property message безопасное сообщение.
 */
public data class DocsJobFailure(
    public val code: String,
    public val message: String,
)
