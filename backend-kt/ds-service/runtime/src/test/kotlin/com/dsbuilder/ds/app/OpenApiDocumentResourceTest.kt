@file:Suppress("ktlint:standard:max-line-length")

package com.dsbuilder.ds.app

import com.dsbuilder.ds.designsystems.presentation.CreateDesignSystemVersionRequest
import com.dsbuilder.ds.designsystems.presentation.RevertDraftChangeRequest
import com.dsbuilder.ds.designsystems.presentation.RevertDraftChangesRequest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Contract tests for the static OpenAPI allowlist. */
class OpenApiDocumentResourceTest {
    private val document = OpenApiDocumentResource(Json).create()
    private val paths = document.getValue("paths").jsonObject

    @Test
    fun `token values document canonical persistence and unchanged empty semantics`() {
        val schemas = document.getValue("components").jsonObject.getValue("schemas").jsonObject
        val output = schemas.getValue("TokenValue").jsonObject.getValue("properties").jsonObject
            .getValue("value").jsonObject.getValue("description").jsonPrimitive.content
        assertTrue("массив" in output && "до записи" in output && "мигрирована" in output)
        assertTrue("null" in output && "пустые" in output)
        listOf("CreateTokenValue", "UpdateTokenValue").forEach { name ->
            val input = schemas.getValue(name).jsonObject.getValue("properties").jsonObject
                .getValue("value").jsonObject.getValue("description").jsonPrimitive.content
            assertTrue("после предметной проверки" in input && "из одного элемента" in input)
        }
    }

    @Test
    fun `journal selection revert documents its selection plan and confirmation`() {
        val schemas = document.getValue("components").jsonObject.getValue("schemas").jsonObject
        val request = schemas.getValue("RevertJournalSelectionRequest").jsonObject
        assertEquals(
            setOf("draftId", "draftRevision", "selection"),
            request.getValue("required").jsonArray.map { it.jsonPrimitive.content }.toSet(),
        )
        val selection = schemas.getValue("JournalRevertSelection").jsonObject.getValue("properties").jsonObject
        assertEquals(
            setOf("ids", "filter"),
            selection.getValue("mode").jsonObject.getValue("enum").jsonArray.map { it.jsonPrimitive.content }.toSet(),
        )
        assertEquals("200", selection.getValue("actionIds").jsonObject.getValue("maxItems").jsonPrimitive.content)
        val plan = schemas.getValue("JournalRevertPlanResponse").jsonObject.getValue("properties").jsonObject
        assertEquals(
            setOf("draftRevision", "fingerprint", "selectedCount", "related", "affectedSources", "blockedReason"),
            plan.keys,
        )
        val command = paths.getValue("/api/design-systems/{designSystemId}/changes/revert-selection").jsonObject
            .getValue("post").jsonObject
        assertTrue("REVERT_SELECTION_STALE" in command.toString())
    }

    @Test
    fun `journal reset accepts an optional source and describes affected sources for confirmation`() {
        val schemas = document.getValue("components").jsonObject.getValue("schemas").jsonObject
        val request = schemas.getValue("RevertJournalDraftRequest").jsonObject
        assertEquals(
            setOf("draftId", "draftRevision"),
            request.getValue("required").jsonArray
                .map { it.jsonPrimitive.content }.toSet(),
        )
        val source = request.getValue("properties").jsonObject.getValue("source").jsonObject
        val expected = setOf("themes", "palette", "colors", "typography", "sizes", "components", "documentation")
        assertEquals(expected, source.getValue("enum").jsonArray.map { it.jsonPrimitive.content }.toSet())
        val affected = schemas.getValue("JournalActionSummary").jsonObject
            .getValue("properties").jsonObject.getValue("affectedSources").jsonObject
        assertEquals("array", affected.getValue("type").jsonPrimitive.content)
        assertEquals(
            expected,
            affected.getValue("items").jsonObject.getValue("enum").jsonArray
                .map { it.jsonPrimitive.content }.toSet(),
        )
    }

    @Test
    fun `OpenAPI YAML has no duplicate mapping keys`() {
        val options = LoaderOptions().apply { isAllowDuplicateKeys = false }
        val resource =
            requireNotNull(javaClass.classLoader.getResourceAsStream("dsbuilder/ds/openapi/documentation.yaml"))
        val parsed = resource.bufferedReader().use { Yaml(SafeConstructor(options)).load<Any?>(it) }
        assertTrue(parsed is Map<*, *>)
    }

    @Test
    fun `public read catalog covers system reads and keeps diagnostic and general catalogs closed`() {
        val resource = OpenApiDocumentResource(Json)
        val catalog = resource.publicReads()
        val closed = setOf(
            "/changes/summary", "/changes/token-ids", "/changes", "/events", "/compatibility",
            "/changes/actions", "/changes/actions/{actionId}",
            "/documents/design",
            "/catalog/components", "/component-templates", "/core-settings", "/core-releases",
            // Экспорт отдаёт весь черновик архивом и требует права проекта, публичным чтением он не является.
            "/export",
        ).map { "/api/design-systems/{designSystemId}$it" }.toSet()
        val expected = resource.operations().filter {
            it.method == "GET" && "{designSystemId}" in it.path && it.path !in closed ||
                it.method == "POST" && it.path.endsWith("/component-config/export") ||
                it.method == "POST" && it.path.endsWith("/component-config/web-adapter")
        }.map { it.method to it.path }.toSet()
        assertEquals(74, expected.size)
        assertEquals(expected, catalog.operations.map { it.method to it.path }.toSet())
        assertEquals(
            setOf(
                "/api/design-systems/catalog/icons",
                "/api/design-systems/catalog/compose-preview/plugin",
                "/api/design-systems/catalog/web-preview/plugin",
            ),
            catalog.sharedGetPaths,
        )
        for (operation in catalog.operations) {
            val path = operation.path.replace("{designSystemId}", "550e8400-e29b-41d4-a716-446655440000")
                .replace(Regex("\\{[^}]+}"), "resource")
            assertEquals(operation, catalog.find(operation.method, path))
            for (method in setOf("PATCH", "PUT", "DELETE")) assertEquals(null, catalog.find(method, path))
        }
        for (path in closed) assertEquals(null, catalog.find("GET", path))
        assertEquals(null, catalog.find("GET", "/api/design-systems/catalog/palette"))
    }

    @Test
    fun `preview upload documents ordinary replacement with no default write`() {
        val admin = document.getValue("x-admin-preview-publication").jsonObject
        for (platform in listOf("compose", "web")) {
            val operation = admin.getValue(
                "/api/admin/$platform-preview/plugin-builds",
            ).jsonObject.getValue("post").jsonObject
            val parameters = operation.getValue("parameters").jsonArray.associateBy {
                it.jsonObject.getValue("name").jsonPrimitive.content
            }
            assertFalse("replaceDevPreview" in parameters)
            assertEquals(
                "true",
                parameters.getValue(
                    "dryRun",
                ).jsonObject.getValue("schema").jsonObject.getValue("default").jsonPrimitive.content,
            )
            assertTrue("PREVIEW_BUILD_PINNED" in operation.getValue("description").jsonPrimitive.content)
        }
    }

    @Test
    fun `Core selection documents latest policy while preserving pinned clients`() {
        val operation = paths.getValue(
            "/api/design-systems/{designSystemId}/core-settings/{platform}",
        ).jsonObject.getValue("put").jsonObject
        val schema = operation.getValue(
            "requestBody",
        ).jsonObject.getValue(
            "content",
        ).jsonObject.getValue("application/json").jsonObject.getValue("schema").jsonObject
        val policy = schema.getValue("properties").jsonObject.getValue("selectionMode").jsonObject
        assertEquals("pinned", policy.getValue("default").jsonPrimitive.content)
        assertTrue(policy.getValue("enum").jsonArray.any { it.jsonPrimitive.content == "latest" })
        assertFalse(schema.getValue("required").jsonArray.any { it.jsonPrimitive.content == "releaseId" })
        val release = document.getValue(
            "components",
        ).jsonObject.getValue("schemas").jsonObject.getValue("CoreReleaseSnapshot").jsonObject
        assertTrue("selectionMode" in release.getValue("properties").jsonObject)
    }

    @Test
    fun `specialized value writes document repeatable responses`() {
        val operations = listOf(
            "/api/design-systems/{designSystemId}/tenants/{tenantId}/size-tokens/{tokenId}/value" to "put",
            "/api/design-systems/{designSystemId}/tenants/{tenantId}/typography-styles/{tokenId}" to "patch",
        )
        for ((path, method) in operations) {
            val operation = paths.getValue(path).jsonObject.getValue(method).jsonObject
            assertTrue(
                operation.getValue("parameters").jsonArray.any {
                    it.jsonObject["\$ref"]?.jsonPrimitive?.content == "#/components/parameters/OptionalIdempotencyKey"
                },
            )
            assertTrue("IDEMPOTENCY_KEY_REUSED" in operation.getValue("description").jsonPrimitive.content)
            assertTrue("409" in operation.getValue("responses").jsonObject)
        }
    }

    @Test
    fun `versioned read contract keeps array bodies and exposes metadata outside them`() {
        val lists = listOf(
            "/api/design-systems/{designSystemId}/tokens",
            "/api/design-systems/{designSystemId}/components",
            "/api/design-systems/{designSystemId}/tenants",
            "/api/design-systems/{designSystemId}/token-groups",
            "/api/design-systems/{designSystemId}/changes",
            "/api/design-systems/{designSystemId}/components/{componentId}/styles",
            "/api/design-systems/{designSystemId}/versions",
        )
        lists.forEach { path ->
            val operation = paths.getValue(path).jsonObject.getValue("get").jsonObject
            val parameters = operation.getValue("parameters").jsonArray.mapNotNull {
                it.jsonObject["\$ref"]?.jsonPrimitive?.content
            }
            assertTrue("#/components/parameters/ModelVersion" in parameters, path)
            assertTrue("#/components/parameters/PageLimit" in parameters, path)
            assertTrue("#/components/parameters/PageCursor" in parameters, path)
            val response = operation.getValue("responses").jsonObject.getValue("200").jsonObject
            val headers = response.getValue("headers").jsonObject
            assertTrue(
                headers.keys.containsAll(listOf("X-DS-Read-Context", "X-DS-Page-Limit", "X-DS-Next-Cursor")),
                path,
            )
            val schema = response.getValue("content").jsonObject.getValue("application/json")
                .jsonObject.getValue("schema").jsonObject
            assertEquals("array", schema.getValue("type").jsonPrimitive.content, path)
        }
        val appearance = paths.getValue(
            "/api/design-systems/{designSystemId}/appearances/{id}/variations",
        ).jsonObject.getValue("get").jsonObject
        val parameters = appearance.getValue("parameters").jsonArray
        assertFalse(
            parameters.any {
                it.jsonObject["name"]?.jsonPrimitive?.content == "designSystemId" &&
                    it.jsonObject["in"]?.jsonPrimitive?.content == "query"
            },
        )
        assertTrue("404" in appearance.getValue("responses").jsonObject)
        listOf("nginx.local.conf", "nginx.prod.conf.template").forEach { name ->
            val gateway = File("../../identity-gateway/gateway/$name").readText()
            val expose = gateway.lineSequence().single { it.contains("add_header Access-Control-Expose-Headers") }
            assertTrue(
                expose.contains("X-DS-Read-Context") && expose.contains("X-DS-Page-Limit") &&
                    expose.contains("X-DS-Next-Cursor") && expose.contains("Content-Disposition"),
                name,
            )
        }
    }

    @Test
    fun `addressed token reads share a bounded UUID filter without changing response arrays`() {
        for (path in listOf(
            "/api/design-systems/{designSystemId}/tokens",
            "/api/design-systems/{designSystemId}/tenants/{id}/token-values",
        )) {
            val operation = paths.getValue(path).jsonObject.getValue("get").jsonObject
            assertTrue(
                operation.getValue("parameters").jsonArray.any {
                    it.jsonObject["\$ref"]?.jsonPrimitive?.content == "#/components/parameters/TokenIdsFilter"
                },
            )
        }
        val filter = document.getValue("components").jsonObject.getValue("parameters").jsonObject
            .getValue("TokenIdsFilter").jsonObject
        assertEquals("200", filter.getValue("schema").jsonObject.getValue("maxItems").jsonPrimitive.content)
        assertEquals("false", filter.getValue("explode").jsonPrimitive.content)
    }

    @Test
    fun `palette and color operations document version reads and optional revision metadata`() {
        listOf(
            "/api/design-systems/{designSystemId}/tenants/{tenantId}/palette",
            "/api/design-systems/{designSystemId}/tenants/{tenantId}/palette/links",
            "/api/design-systems/{designSystemId}/token-groups",
        ).forEach { path ->
            val parameters = paths.getValue(path).jsonObject.getValue("get").jsonObject.getValue("parameters").jsonArray
            assertTrue(
                parameters.any {
                    it.jsonObject["\$ref"]?.jsonPrimitive?.content == "#/components/parameters/VersionId"
                },
            )
        }
        listOf(
            "/api/design-systems/{designSystemId}/tenants/{tenantId}/palette/groups",
            "/api/design-systems/{designSystemId}/tenants/{tenantId}/color-tokens",
            "/api/design-systems/{designSystemId}/tenants/{tenantId}/token-groups",
        ).forEach { path ->
            val operation = paths.getValue(path).jsonObject.getValue("post").jsonObject
            val parameters = operation.getValue("parameters").jsonArray.mapNotNull {
                it.jsonObject["\$ref"]?.jsonPrimitive?.content
            }
            assertTrue("#/components/parameters/OptionalBaseRevision" in parameters)
            assertTrue("#/components/parameters/OptionalIdempotencyKey" in parameters)
            val created = operation.getValue("responses").jsonObject.getValue("201").jsonObject
            assertTrue("X-DS-Mutation-Metadata" in created.getValue("headers").jsonObject)
            assertTrue("X-DS-Mutation-Metadata-Truncated" in created.getValue("headers").jsonObject)
        }
        val schemas = document.getValue("components").jsonObject.getValue("schemas").jsonObject
        val value = schemas.getValue("ColorTokenValueItem").jsonObject
        assertTrue("baseRevision" in value.getValue("properties").jsonObject)
        assertFalse(value.getValue("required").jsonArray.any { it.jsonPrimitive.content == "baseRevision" })
        val members = schemas.getValue("ColorTokenMemberValuesById").jsonObject.getValue("properties").jsonObject
        assertEquals("1", members.getValue("values").jsonObject.getValue("minItems").jsonPrimitive.content)
    }

    /** Токены размеров: чтение на границе версии, предметные мутации с метаданными и без `editRevision`. */
    @Test
    fun `size token operations document version reads and subject mutations`() {
        val base = "/api/design-systems/{designSystemId}/tenants/{tenantId}/size-tokens"
        val operations = mapOf(
            "get" to paths.getValue(base),
            "post" to paths.getValue(base),
            "put" to paths.getValue("$base/{tokenId}/value"),
            "delete" to paths.getValue("$base/{tokenId}"),
        ).mapValues { (method, item) -> item.jsonObject.getValue(method).jsonObject }
        fun refs(method: String) = operations.getValue(method).getValue("parameters").jsonArray.mapNotNull {
            it.jsonObject["\$ref"]?.jsonPrimitive?.content
        }
        assertTrue("#/components/parameters/VersionId" in refs("get"))
        listOf("post", "put", "delete").forEach { method ->
            assertTrue("#/components/parameters/OptionalBaseRevision" in refs(method), method)
            val responses = operations.getValue(method).getValue("responses").jsonObject
            val success = responses.getValue(if (method == "post") "201" else "200").jsonObject
            assertTrue("X-DS-Mutation-Metadata" in success.getValue("headers").jsonObject, method)
            assertTrue("X-DS-Mutation-Metadata-Truncated" in success.getValue("headers").jsonObject, method)
            assertEquals(method != "delete", "409" in responses, method)
        }
        assertTrue("#/components/parameters/OptionalIdempotencyKey" in refs("post"))
        val schemas = document.getValue("components").jsonObject.getValue("schemas").jsonObject
        listOf("SizeTokens", "UpdateSizeTokenValueRequest", "SizeTokenUpdated", "CreateSizeTokenRequest").forEach {
            assertFalse("editRevision" in schemas.getValue(it).jsonObject.getValue("properties").jsonObject, it)
        }
        assertTrue("colorRef" in schemas.getValue("SizeShadowLayer").jsonObject.getValue("properties").jsonObject)
    }

    /** Вид значения цветового токена: признак своего значения, тип в ответе и исходное значение при чтении. */
    @Test
    fun `color token values document value kinds overridden type and source value`() {
        val schemas = document.getValue("components").jsonObject.getValue("schemas").jsonObject
        val item = schemas.getValue("ColorTokenValueItem").jsonObject
        assertTrue("overridden" in item.getValue("properties").jsonObject)
        assertFalse(item.getValue("required").jsonArray.any { it.jsonPrimitive.content == "overridden" })
        assertTrue("detached" in item.getValue("properties").jsonObject)
        assertFalse(item.getValue("required").jsonArray.any { it.jsonPrimitive.content == "detached" })
        assertTrue("NativeColorLayer" in item.getValue("properties").jsonObject.getValue("value").toString())
        val values = schemas.getValue("ColorTokenValues").jsonObject
        assertEquals(
            setOf("editRevision", "type"),
            values.getValue("required").jsonArray.map { it.jsonPrimitive.content }.toSet(),
        )
        val response = paths.getValue(
            "/api/design-systems/{designSystemId}/tenants/{tenantId}/color-tokens/{tokenId}/values",
        ).jsonObject
            .getValue("put").jsonObject.getValue("responses").jsonObject.getValue("200").toString()
        assertTrue("ColorTokenValues" in response)
        val tenantValue = schemas.getValue("TenantTokenValue").toString()
        assertTrue("overridden" in tenantValue && "#/components/schemas/TokenValue" in tenantValue)
        assertTrue("detached" in tenantValue)
        // sourceValue и paletteRef — в общей схеме: общий GET /api/design-systems/{designSystemId}/token-values
        // отдаёт ту же форму, что чтение темы.
        val tokenValue = schemas.getValue("TokenValue").jsonObject.getValue("properties").jsonObject
        assertTrue("sourceValue" in tokenValue && "paletteRef" in tokenValue)
        val list = paths.getValue(
            "/api/design-systems/{designSystemId}/token-values",
        ).jsonObject.getValue("get").jsonObject
        assertTrue("sourceValue" in list.getValue("description").jsonPrimitive.content)
    }

    /** Отмена параметра расширяет существующий маршрут, не меняя смысл пустого запроса. */
    @Test
    fun `revert accepts optional parameter paths without adding a route`() {
        val operation = paths.getValue("/api/design-systems/{designSystemId}/changes/{changeId}/revert")
            .jsonObject.getValue("post").jsonObject
        assertEquals("false", operation.getValue("requestBody").jsonObject.getValue("required").jsonPrimitive.content)
        assertTrue("400" in operation.getValue("responses").jsonObject)
        val schemas = document.getValue("components").jsonObject.getValue("schemas").jsonObject
        assertTrue(
            "parameterRevertSupported" in schemas.getValue("DraftChange").jsonObject
                .getValue("properties").jsonObject,
        )
        assertEquals(
            "32",
            schemas.getValue("RevertDraftChange").jsonObject.getValue("properties")
                .jsonObject.getValue("paths").jsonObject.getValue("maxItems").jsonPrimitive.content,
        )
        assertTrue(Json.decodeFromString<RevertDraftChangeRequest>("{}").paths.isEmpty())
        assertEquals(
            setOf("/value/fontSize"),
            Json.decodeFromString<RevertDraftChangeRequest>(
                """{"paths":["/value/fontSize"]}""",
            ).paths,
        )
    }

    /** Пакетный откат — отдельный маршрут с обязательным телом, ограниченным числом записей и правом записи. */
    @Test
    fun `batch revert is a separate write operation with bounded changes`() {
        val operation = paths.getValue("/api/design-systems/{designSystemId}/changes/revert").jsonObject
            .getValue("post").jsonObject
        assertEquals("design-systems:write", operation.getValue("x-permission").jsonPrimitive.content)
        assertEquals("true", operation.getValue("requestBody").jsonObject.getValue("required").jsonPrimitive.content)
        val changes = document.getValue("components").jsonObject.getValue("schemas").jsonObject
            .getValue("RevertDraftChanges").jsonObject.getValue("properties").jsonObject.getValue("changes").jsonObject
        assertEquals("1", changes.getValue("minItems").jsonPrimitive.content)
        assertEquals("200", changes.getValue("maxItems").jsonPrimitive.content)
        val request = Json.decodeFromString<RevertDraftChangesRequest>(
            """{"changes":[{"changeId":"c","expectedRevision":3}]}""",
        )
        assertEquals(3, request.changes.single().expectedRevision)
    }

    /** Адресная команда и ограниченное чтение целей имеют разные права и явную границу черновика. */
    @Test
    fun `addressed revert and token targets describe bounded draft scoped contracts`() {
        val write = paths.getValue("/api/design-systems/{designSystemId}/changes/revert-by-address")
            .jsonObject.getValue("post").jsonObject
        val read = paths.getValue("/api/design-systems/{designSystemId}/changes/token-targets")
            .jsonObject.getValue("post").jsonObject
        assertEquals("design-systems:write", write.getValue("x-permission").jsonPrimitive.content)
        assertEquals("design-systems:read", read.getValue("x-permission").jsonPrimitive.content)
        for (operation in listOf(write, read)) {
            assertTrue("409" in operation.getValue("responses").jsonObject)
            assertEquals(
                "true",
                operation.getValue("requestBody").jsonObject.getValue("required").jsonPrimitive.content,
            )
        }
        val schemas = document.getValue("components").jsonObject.getValue("schemas").jsonObject
        for ((name, field) in listOf("AddressedRevertRequest" to "targets", "TokenTargetsRequest" to "tokenIds")) {
            val schema = schemas.getValue(name).jsonObject
            assertTrue(schema.getValue("required").jsonArray.any { it.jsonPrimitive.content == "draftId" })
            val items = schema.getValue("properties").jsonObject.getValue(field).jsonObject
            assertEquals("1", items.getValue("minItems").jsonPrimitive.content)
            assertEquals("200", items.getValue("maxItems").jsonPrimitive.content)
        }
    }

    /** Примечания не обязательны ни в контракте, ни при чтении запроса публикации. */
    @Test
    fun `publication notes are optional`() {
        val schema = document.getValue("components").jsonObject.getValue("schemas").jsonObject
            .getValue("CreateDesignSystemVersion").jsonObject
        assertFalse(schema.getValue("required").jsonArray.any { it.jsonPrimitive.content == "changelog" })
        val notes = schema.getValue("properties").jsonObject.getValue("changelog").jsonObject
        assertFalse("minLength" in notes)

        val request = Json.decodeFromString<CreateDesignSystemVersionRequest>(
            """{"draftId":"draft","draftRevision":0,"version":"1.0.0"}""",
        )
        assertEquals("", request.changelog)
    }

    /** Every manifest operation is represented exactly once. */
    @Test
    fun `contains the complete included operation set`() {
        val operationCount = paths.values.sumOf { it.jsonObject.size }

        // Включая шаблоны компонентов, пакет редактора, полный и адресный откат, цели инспектора, группы типографии,
        // каталог иконок, дублирование темы, состояния цветового токена, расчёт и отмену выбора журнала, экспорт и
        // импорт тем архивом.
        assertEquals(233, operationCount)
        val options = paths.getValue("/api/design-systems/compose-core-options").jsonObject.getValue("get").jsonObject
        assertEquals("design-systems:write", options.getValue("x-permission").jsonPrimitive.content)
        assertTrue("/api/design-systems/{designSystemId}/color-token-usages" in paths)
        assertTrue("/api/design-systems/{designSystemId}/tenants/{id}/duplicates" in paths)
        assertTrue("/api/design-systems/{designSystemId}/components/{componentId}/editor-bundle" in paths)
        assertTrue("/api/design-systems/{designSystemId}/changes/summary" in paths)
        assertTrue("/api/design-systems/{designSystemId}/changes/actions" in paths)
        assertTrue("/api/design-systems/{designSystemId}/changes/actions/{actionId}" in paths)
        assertTrue("/api/design-systems/{designSystemId}/changes/actions/{actionId}/revert" in paths)
        assertTrue("/api/design-systems/{designSystemId}/changes/revert-draft" in paths)
        assertTrue("/api/design-systems/{designSystemId}/changes/revert-selection/preview" in paths)
        assertTrue("/api/design-systems/{designSystemId}/changes/revert-selection" in paths)
        assertTrue("/api/design-systems/catalog/web-preview/plugin" in paths)
        assertTrue("/api/design-systems" in paths)
        assertTrue("/api/design-systems/{designSystemId}/component-config/import" in paths)
        assertTrue("/api/design-systems/{designSystemId}/component-config/web-adapter" in paths)
        assertFalse("/api/design-systems/{designSystemId}/component-configurations" in paths)
    }

    @Test
    fun `theme duplicate and token values by token document their contracts`() {
        val duplicate = paths.getValue("/api/design-systems/{designSystemId}/tenants/{id}/duplicates").jsonObject
            .getValue("post").jsonObject
        assertEquals("tenants:write", duplicate.getValue("x-permission").jsonPrimitive.content)
        assertEquals(
            setOf("201", "400", "404", "409"),
            duplicate.getValue("responses").jsonObject.keys,
        )
        val list = paths.getValue("/api/design-systems/{designSystemId}/token-values").jsonObject
            .getValue("get").jsonObject
        val tokenIds = list.getValue("parameters").jsonArray.map { it.jsonObject }
            .single { it["name"]?.jsonPrimitive?.content == "tokenIds" }
        assertEquals("query", tokenIds.getValue("in").jsonPrimitive.content)
        assertEquals("20", tokenIds.getValue("schema").jsonObject.getValue("maxItems").jsonPrimitive.content)
    }

    @Test
    fun `color token states document their contracts`() {
        val prefix = "/api/design-systems/{designSystemId}/tenants/{tenantId}/color-tokens/{tokenId}/states"
        val add = paths.getValue(prefix).jsonObject.getValue("post").jsonObject
        assertEquals("tenants:write", add.getValue("x-permission").jsonPrimitive.content)
        assertEquals(setOf("201", "400", "403", "404", "409", "500"), add.getValue("responses").jsonObject.keys)
        val delete = paths.getValue("$prefix/{state}").jsonObject.getValue("delete").jsonObject
        assertEquals("tenants:write", delete.getValue("x-permission").jsonPrimitive.content)
        val state = delete.getValue("parameters").jsonArray.map { it.jsonObject }
            .single { it["name"]?.jsonPrimitive?.content == "state" }
        assertEquals(
            listOf("hover", "active", "brightness"),
            state.getValue("schema").jsonObject.getValue("enum").jsonArray.map { it.jsonPrimitive.content },
        )
    }

    /** Операции групп манифеста с `origin: ds-service` есть в документе с тем же методом и правом. */
    @Test
    fun `ds-service operations of the manifest match the document`() {
        val manifest = Json.parseToJsonElement(File("../contracts/route-manifest.json").readText()).jsonObject
        val prefix = manifest.getValue("internalPrefix").jsonPrimitive.content
        val expected = manifest.getValue("groups").jsonArray
            .map { it.jsonObject }
            .filter { it["origin"]?.jsonPrimitive?.content == "ds-service" }
            .flatMap { group -> group.getValue("operations").jsonArray.map { it.jsonArray } }
            .map { operation ->
                Triple(
                    operation[0].jsonPrimitive.content.lowercase(),
                    prefix + operation[1].jsonPrimitive.content,
                    operation[5].jsonPrimitive.content,
                )
            }
        assertTrue(
            expected.any { (
                _,
                path,
            ),
                ->
                path == "/api/design-systems/{designSystemId}/tenants/{tenantId}/color-tokens"
            },
        )
        expected.forEach { (method, path, permission) ->
            val operation = paths[path]?.jsonObject?.get(method)?.jsonObject
            assertEquals(permission, operation?.get("x-permission")?.jsonPrimitive?.content, "$method $path")
        }
    }

    /** Excluded route families cannot leak into the ds-service contract. */
    @Test
    fun `does not publish excluded routes`() {
        val routeNames = paths.keys.joinToString("\n")

        assertFalse("legacy" in routeNames)
        assertFalse("admin" in routeNames)
        assertFalse("documentation-pages" in routeNames)
        assertFalse("generate" in routeNames)
        assertFalse("/api/design-systems/{designSystemId}/design-system-changes" in routeNames)
        assertFalse("patch" in paths.getValue("/api/design-systems/{designSystemId}/versions/{id}").jsonObject)
        assertFalse("delete" in paths.getValue("/api/design-systems/{designSystemId}/versions/{id}").jsonObject)
        listOf(
            "/api/design-systems/catalog/components/{id}",
            "/api/design-systems/catalog/component-deps/{id}",
            "/api/design-systems/catalog/properties/{id}",
            "/api/design-systems/{designSystemId}/variations/{id}",
            "/api/design-systems/catalog/property-platform-params/{id}",
            "/api/design-systems/{designSystemId}/property-variations/{id}",
            "/api/design-systems/catalog/states/{id}",
        ).forEach { path -> assertFalse("delete" in paths.getValue(path).jsonObject, path) }
    }

    /** DTO schemas and route parameters are inherited from the legacy contract, not emitted as placeholders. */
    @Test
    fun `publishes explicit schemas and parameters`() {
        val schemas = document.getValue("components").jsonObject.getValue("schemas").jsonObject
        assertTrue(schemas.getValue("DesignSystem").jsonObject.getValue("properties").jsonObject.isNotEmpty())

        val idParameters = paths.getValue("/api/design-systems/{designSystemId}").jsonObject
            .getValue("get").jsonObject.getValue("parameters").jsonArray
        assertTrue(idParameters.any { it.jsonObject["name"]?.jsonPrimitive?.content == "designSystemId" })

        val queryParameters = paths.getValue("/api/design-systems/{designSystemId}/component-config").jsonObject
            .getValue("get").jsonObject.getValue("parameters").jsonArray
        assertTrue(
            queryParameters.any { it.jsonObject["\$ref"]?.jsonPrimitive?.content?.endsWith("/VersionId") == true },
        )
        assertEquals(
            setOf("designSystemId", "ds", "version", "appearance", "component", "platform"),
            queryParameters.mapNotNull {
                it.jsonObject["name"]?.jsonPrimitive?.content
            }.toSet(),
        )

        listOf(
            "/api/design-systems/{designSystemId}/tokens" to "post",
            "/api/design-systems/{designSystemId}/appearances/{id}" to "patch",
            "/api/design-systems/{designSystemId}/style-combinations/{id}" to "delete",
            "/api/design-systems/{designSystemId}/component-config/import" to "post",
        ).forEach { (path, method) ->
            val operation = paths.getValue(path).jsonObject.getValue(method).jsonObject
            val parameters = operation.getValue("parameters").jsonArray
            assertTrue(
                parameters.any { it.jsonObject["\$ref"]?.jsonPrimitive?.content?.endsWith("/BaseRevision") == true },
                "$method $path",
            )
            val success = operation.getValue("responses").jsonObject.entries
                .first { it.key.startsWith("2") }.value.jsonObject
            assertTrue("X-DS-Mutation-Metadata" in success.getValue("headers").jsonObject, "$method $path")
        }
    }

    /** Required fields cannot refer to properties absent from the same concrete schema. */
    @Test
    fun `enum properties document their values in the model and the Core meta`() {
        val schemas = document.getValue("components").jsonObject.getValue("schemas").jsonObject
        fun properties(name: String) = schemas.getValue(name).jsonObject.getValue("properties").jsonObject
        listOf("Property", "CreateProperty", "UpdateProperty").forEach { name ->
            val types = properties(name).getValue("type").jsonObject.getValue("enum").jsonArray
                .map { it.jsonPrimitive.content }
            assertTrue("enum" in types, name)
            assertTrue("values" in properties(name), name)
            assertTrue("defaultValue" in properties(name), name)
        }
        val metaProperty = properties("CoreMetaProperty")
        assertTrue(metaProperty.keys.containsAll(listOf("values", "defaultValue")))
        assertFalse("default" in metaProperty)
        assertTrue(schemas.keys.none { it == "ImportApiMetaRequest" || it == "ImportApiMetaReport" })
        assertFalse("invalidEnumValues" in properties("ImportApiMetaResponse"))
        val put = paths.getValue("/api/design-systems/{designSystemId}/appearances/{id}/property-values").jsonObject
            .getValue("put").jsonObject
        assertTrue("invalid_enum_value" in put.getValue("description").jsonPrimitive.content)
    }

    @Test
    fun `schema required fields are declared`() {
        val schemas = document.getValue("components").jsonObject.getValue("schemas").jsonObject
        schemas.forEach { (name, element) ->
            val schema = element.jsonObject
            val properties = schema["properties"]?.jsonObject ?: return@forEach
            val required = schema["required"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            assertTrue(required.all(properties::containsKey), "$name has undeclared required properties")
        }

        val tenantValues = paths.getValue("/api/design-systems/{designSystemId}/tenants/{id}/token-values").jsonObject
        listOf("get", "put").forEach { method ->
            val response = tenantValues.getValue(method).jsonObject.getValue("responses").jsonObject.getValue("200")
            assertTrue(response.toString().contains("TenantTokenValue"), method)
        }

        fun required(name: String) = schemas.getValue(name).jsonObject.getValue("required").jsonArray
            .map { it.jsonPrimitive.content }.toSet()
        assertEquals(
            setOf(
                "id", "tokenId", "tenantId", "paletteId", "platform", "mode", "value", "createdAt", "updatedAt",
            ),
            required("TokenValue"),
        )
        assertEquals(
            setOf(
                "changeId", "versionId", "entityType", "entityId", "operation", "changedPaths",
                "previousValue", "currentValue", "actorId", "changedAt", "editRevision", "parameterRevertSupported",
            ),
            required("DraftChange"),
        )
        assertTrue("preview" in required("Tenant"))
    }
}
