package com.dsbuilder.ds.core.application

/**
 * Прерывает создание ДС с безопасной прикладной причиной и откатом транзакции.
 * @property failure причина отказа, безопасная для HTTP-ответа.
 */
class DesignSystemInitializationException(val failure: DsFailure) : RuntimeException()

/** Возвращает прикладную причину отказа при загрузке или применении стартового пакета. */
inline fun <T> seedResult(block: () -> DsResult<T>): DsResult<T> = try {
    block()
} catch (error: DesignSystemInitializationException) {
    DsResult.Failure(error.failure)
}
