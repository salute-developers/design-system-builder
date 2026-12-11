package com.dsbuilder.ds.app

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import java.util.zip.GZIPInputStream

/** Полные штатные Core и конфигурации, без упрощения AiAnswer для измерения. */
internal class EditorBundlePerformanceFixture(private val client: HttpClient) {
    suspend fun seed(): JsonObject {
        importCore("/compose-seed/core-import.json", false)
        importCore("/web-seed/core-import.json.gz", true)
        val system = json("POST", "/api/design-systems", """{"name":"Editor performance","projectName":"benchmark"}""")
        val id = system.string("id")
        val root = "/api/design-systems/$id"
        json("POST", "$root/tenants", """{"name":"Benchmark theme"}""")
        val catalog = json("GET", "$root/catalog/components").jsonArray
        val components = listOf("Divider", "AiAnswer").associateWith { name ->
            catalog.map { it.jsonObject }.single {
                it.string("name") == name && it.string("platform") == "compose"
            }.string("id")
        }
        val cursor = json("GET", root).jsonObject
        val publication = json(
            "POST",
            "$root/versions",
            JsonObject(
                mapOf(
                    "draftId" to cursor.getValue("draftId"),
                    "draftRevision" to cursor.getValue("draftRevision"),
                    "version" to JsonPrimitive("1.0.0"),
                ),
            ).toString(),
        ).jsonObject
        val metadata = JsonObject(
            mapOf(
                "scenario" to JsonPrimitive("editor-bundle-v1"),
                "system" to JsonPrimitive(id),
                "version" to publication.getValue("id"),
                "components" to JsonObject(components.mapValues { JsonPrimitive(it.value) }),
            ),
        )
        val sizes = buildMap {
            for ((name, component) in components) {
                val body = json("GET", "$root/components/$component/editor-bundle?platform=compose").jsonObject
                put(name, editorBundleSizes(body, name))
            }
        }
        return JsonObject(metadata + ("sizes" to JsonObject(sizes)))
    }

    suspend fun request(
        method: String,
        path: String,
        body: String? = null,
        correlation: String? = null,
    ): HttpResponse =
        client.request(path) {
            this.method = HttpMethod.parse(method)
            header("X-Actor-Type", "user")
            header("X-User-Id", "performance-user")
            header("X-Project-Id", "performance-project")
            header("X-Project-Role", "owner")
            header("X-DS-Client-Id", "performance-editor-client")
            header("X-System-Admin", path.startsWith("/api/admin/").toString())
            header("Idempotency-Key", UUID.randomUUID().toString())
            correlation?.let { header("X-Correlation-Id", it) }
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }

    suspend fun json(method: String, path: String, body: String? = null): JsonElement {
        val response = request(method, path, body)
        val text = response.bodyAsText()
        check(response.status.value in 200..299) { "$method $path: ${response.status}: $text" }
        return Json.parseToJsonElement(text)
    }

    private suspend fun importCore(path: String, compressed: Boolean) {
        val input = requireNotNull(javaClass.getResourceAsStream(path))
        val source = (if (compressed) GZIPInputStream(input) else input).bufferedReader().use {
            Json.parseToJsonElement(it.readText()).jsonObject
        }
        json(
            "POST",
            "/api/admin/component-config/import-api-meta",
            JsonObject(source + ("channel" to JsonPrimitive("stable"))).toString(),
        )
    }
}

internal fun JsonElement.string(key: String): String = jsonObject.getValue(key).jsonPrimitive.content

/** Размеры ответа являются проверяемой частью снимка; AiAnswer нельзя заменить пустым компонентом. */
internal fun editorBundleSizes(body: JsonObject, name: String): JsonObject {
    check(body.getValue("component").string("name") == name)
    check(body["export"] is JsonObject) { "Нет настоящей конфигурации $name" }
    val keys = listOf(
        "properties",
        "appearances",
        "variations",
        "styles",
        "dependencies",
        "dependencyComponents",
        "states",
    )
    val sizes = keys.associateWith { body.getValue(it).jsonArray.size }
    check(sizes.getValue("properties") > 0 && sizes.getValue("appearances") > 0)
    if (name == "AiAnswer") {
        check(sizes.getValue("properties") >= 20) { "Неполный AiAnswer: $sizes" }
        check(sizes.getValue("variations") >= 2 && sizes.getValue("styles") >= 6)
        check(sizes.getValue("dependencies") >= 4 && sizes.getValue("dependencyComponents") >= 4)
    }
    return JsonObject(sizes.mapValues { JsonPrimitive(it.value) })
}

/** Порядок объектов с id не влияет на эквивалентность ответа; остальной порядок сохраняется. */
internal fun canonicalBundle(value: JsonElement): JsonElement = when (value) {
    is JsonObject -> JsonObject(value.toSortedMap().mapValues { canonicalBundle(it.value) })
    is JsonArray -> {
        val items = value.map(::canonicalBundle)
        JsonArray(if (items.all { it is JsonObject && "id" in it }) items.sortedBy { it.string("id") } else items)
    }
    else -> value
}
