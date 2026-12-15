package com.dsbuilder.ds.components.application

/**
 * Нарушение предметного правила операции редактора оформления.
 *
 * Исключение бросает слой `data` внутри транзакции, а use case превращает его в отказ `422` с кодом [code],
 * что откатывает транзакцию целиком.
 */
class EditorRuleViolationException(
    /** Устойчивый код отказа, например `axis_locked`. */
    val code: String,
    /** Безопасное сообщение для клиента. */
    message: String,
    /** Отказ является конфликтом состояния (`409`), а не недопустимой операцией (`422`). */
    val conflict: Boolean = false,
    /** Отказ является ошибкой значения запроса (`400`), а не недопустимой операцией (`422`). */
    val invalid: Boolean = false,
    /** Безопасные подробности отказа `400`, например имя свойства и значение. */
    val details: Map<String, String> = emptyMap(),
    /** Списочные подробности отказа `400`, например допустимые значения `allowed`. */
    val listDetails: Map<String, List<String>> = emptyMap(),
    /** Структурные подробности отказа `422`; отдаются объектом `details` вместе с полем `code`. */
    val unprocessableDetails: kotlinx.serialization.json.JsonObject? = null,
) : RuntimeException(message)
