package com.dsbuilder.ds.app

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Команда отмены действия, содержащего выбранный предметный адрес интеграционного сценария. */
internal data class JournalRevertTestCommand(val path: String, val body: String)

internal suspend fun journalGroupRevertCommand(
    owner: String,
    change: JsonObject,
    read: suspend (String) -> JsonObject,
): JournalRevertTestCommand? {
    val root = "/api/design-systems/$owner/changes"
    var listCursor: String? = null
    do {
        val suffix = listCursor?.let { "&cursor=$it" }.orEmpty()
        val page = read("$root/actions?limit=200$suffix")
        val snapshot = page.getValue("snapshot").jsonPrimitive.content
        for (action in page.getValue("items").jsonArray.map { it.jsonObject }.filter {
            it.getValue("grouped").jsonPrimitive.content == "true"
        }) {
            val id = action.getValue("actionId").jsonPrimitive.content
            var memberCursor: String? = null
            do {
                val continuation = memberCursor?.let { "&cursor=$it" }.orEmpty()
                val details = read("$root/actions/$id?snapshot=$snapshot&limit=200$continuation")
                if (details.getValue("items").jsonArray.any {
                        val member = it.jsonObject
                        member["entityType"] == change["entityType"] && member["entityId"] == change["entityId"]
                    }
                ) {
                    val body = JsonObject(
                        mapOf(
                            "draftId" to change.getValue("versionId"),
                            "fingerprint" to details.getValue("fingerprint"),
                        ),
                    )
                    return JournalRevertTestCommand("$root/actions/$id/revert", body.toString())
                }
                memberCursor = (details["nextCursor"] as? JsonPrimitive)?.content?.takeUnless { it == "null" }
            } while (memberCursor != null)
        }
        listCursor = (page["nextCursor"] as? JsonPrimitive)?.content?.takeUnless { it == "null" }
    } while (listCursor != null)
    return null
}
