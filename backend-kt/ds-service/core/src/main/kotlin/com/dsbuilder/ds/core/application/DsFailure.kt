package com.dsbuilder.ds.core.application

/** Failures safe to expose through the HTTP boundary. */
sealed interface DsFailure {
    /** Invalid request with a stable [code] and safe [details]. */
    data class InvalidRequest(
        val code: String,
        val details: Map<String, String> = emptyMap(),
        /** Whether this validation-shaped failure originated at the persistence boundary. */
        val transactionFailure: Boolean = false,
        /** Текст для пользователя; передаётся в `message` ответа. */
        val message: String? = null,
        /** Списочные подробности, например допустимые значения `allowed` у `invalid_enum_value`. */
        val listDetails: Map<String, List<String>> = emptyMap(),
    ) : DsFailure

    /** Authorization policy denied the operation. */
    data object Forbidden : DsFailure

    /** Resource is absent or belongs to another project. */
    data object NotFound : DsFailure

    /** Persistence conflict identified by stable [code]. */
    data class Conflict(
        val code: String,
        /** Актуальная ревизия ресурса при optimistic-concurrency конфликте. */
        val editRevision: Int? = null,
        /** Актуальный черновик при конфликте публикации. */
        val draftId: String? = null,
        /** Актуальная редакция черновика при конфликте публикации. */
        val draftRevision: Long? = null,
        /** Whether this conflict originated at the persistence boundary. */
        val transactionFailure: Boolean = false,
        /** Текст для пользователя; передаётся в `message` ответа. */
        val message: String? = null,
        /** Числовые подробности конфликта, например `steps` у `PALETTE_STEP_MISSING`. */
        val details: Map<String, List<Int>> = emptyMap(),
        /** Строковые подробности конфликта, например `names` у `TENANT_NAME_CONFLICT`; выводятся рядом с [details]. */
        val textDetails: Map<String, List<String>> = emptyMap(),
        /** Выбранный контекст при несовместимости настроек и Core. */
        val coreContext: ModelReadContext? = null,
        /** Число блокирующих проблем выбранного контекста. */
        val blockingCount: Int? = null,
        /** Относительный API-путь полного отчёта. */
        val compatibilityPath: String? = null,
    ) : DsFailure

    /**
     * Valid request whose processing failed with stable [code] and safe public [message]. Структурные [details]
     * (например, `coreProp` у `VARIATION_CORE_PROP_CONFLICT`) отдаются объектом вместе с полем `code`.
     */
    data class Unprocessable(
        val code: String,
        val message: String,
        /** Атрибуты отказа при выборе кандидата стартового набора. */
        val fields: Map<String, String> = emptyMap(),
        val details: kotlinx.serialization.json.JsonObject? = null,
    ) : DsFailure

    /** Required external [dependency] is unavailable. */
    data class DependencyUnavailable(val dependency: String) : DsFailure

    /** Unexpected implementation failure without internal details. */
    data object TechnicalFailure : DsFailure
}
