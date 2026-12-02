package com.dsbuilder.ds.core.application

/**
 * Прерывает создание ДС с безопасной прикладной причиной и откатом транзакции.
 * @property failure причина отказа, безопасная для HTTP-ответа.
 */
class DesignSystemInitializationException(val failure: DsFailure) : RuntimeException()
