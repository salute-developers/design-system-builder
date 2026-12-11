package com.dsbuilder.ds.app

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.security.MessageDigest

/** Отпечаток всего канонического ответа, включая значения конфигурации и выгрузку. */
internal fun verifyBundleFingerprint(body: JsonElement, baseline: String?, path: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(canonicalBundle(body).toString().toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    check(
        baseline == null || digest == baseline,
    ) { "Содержимое ответа отличается от снимка: $path ($digest != $baseline)" }
    return digest
}

/** Старый снимок с одними размерами не доказывает эквивалентность между сборками. */
internal fun requireBundleFingerprints(metadata: JsonObject): JsonObject {
    val fingerprints = requireNotNull(metadata["fingerprints"]?.jsonObject) {
        "В снимке нет SHA-256 ответов; создайте новый через performanceFixtureExport на исходной сборке"
    }
    for (name in listOf("Divider", "AiAnswer")) {
        for (boundary in listOf("draft", "published")) {
            require(fingerprints["$name-$boundary"]?.toString()?.trim('"')?.matches(Regex("[0-9a-f]{64}")) == true) {
                "В снимке отсутствует SHA-256 для $name-$boundary"
            }
        }
    }
    return fingerprints
}
