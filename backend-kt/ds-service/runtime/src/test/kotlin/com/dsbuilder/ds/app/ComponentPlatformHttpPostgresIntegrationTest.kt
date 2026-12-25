@file:Suppress("ktlint:standard:max-line-length")

package com.dsbuilder.ds.app

import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.sql.DriverManager
import java.sql.SQLException
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Platform identity of components, deprecated platform names and the platform-aware component-config routes
 * (change split-component-platforms-and-api-deprecated, mirrored from db-service).
 */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class ComponentPlatformHttpPostgresIntegrationTest {
    private val json = Json { ignoreUnknownKeys = false }

    @Test
    fun `a component is identified by its name and platform`() = withService {
        val missing = post("/api/design-systems/catalog/components", """{"name":"Avatar"}""", admin = true)
        val invalid =
            post("/api/design-systems/catalog/components", """{"name":"Avatar","platform":"android"}""", admin = true)
        assertEquals(HttpStatusCode.BadRequest, missing.status)
        assertEquals(HttpStatusCode.BadRequest, invalid.status)

        val compose =
            post("/api/design-systems/catalog/components", """{"name":"Avatar","platform":"compose"}""", admin = true)
        val xml = post("/api/design-systems/catalog/components", """{"name":"Avatar","platform":"xml"}""", admin = true)
        assertEquals(HttpStatusCode.Created, compose.status, compose.bodyAsText())
        assertEquals(HttpStatusCode.Created, xml.status, xml.bodyAsText())
        assertEquals("compose", field(compose.bodyAsText(), "platform"))
        assertEquals("xml", field(xml.bodyAsText(), "platform"))
        assertNotEquals(id(compose.bodyAsText()), id(xml.bodyAsText()))

        val duplicate =
            post("/api/design-systems/catalog/components", """{"name":"Avatar","platform":"compose"}""", admin = true)
        assertTrue(duplicate.status.value >= 400, "a duplicate (name, platform) must be rejected: ${duplicate.status}")
        assertEquals(2, count("components WHERE name = 'Avatar'"))
    }

    @Test
    fun `the platform of a property alias follows its component and deprecation is stored per alias`() = withService {
        val component =
            id(
                post(
                    "/api/design-systems/catalog/components",
                    """{"name":"Toast","platform":"xml"}""",
                    admin = true,
                ).bodyAsText(),
            )
        val property = id(
            post(
                "/api/design-systems/catalog/properties",
                """{"componentId":"$component","name":"textColor","type":"color"}""",
                admin = true,
            )
                .bodyAsText(),
        )
        val designSystem =
            id(post("/api/design-systems", """{"name":"toast","projectName":"toast"}""", owner = true).bodyAsText())
        val linked = post(
            "/api/design-systems/$designSystem/design-system-components",
            """{"componentId":"$component"}""",
            admin = true,
        )
        assertEquals(HttpStatusCode.Created, linked.status, linked.bodyAsText())
        val variation = id(
            post(
                "/api/design-systems/$designSystem/variations",
                """{"componentId":"$component","name":"view"}""",
                admin = true,
            ).bodyAsText(),
        )
        val propertyVariationBody = """{"propertyId":"$property","variationId":"$variation"}"""
        val propertyVariation = post(
            "/api/design-systems/$designSystem/property-variations",
            propertyVariationBody,
            admin = true,
            idempotencyKey = "property-variation-replay",
        )
        val replayedPropertyVariation = post(
            "/api/design-systems/$designSystem/property-variations",
            propertyVariationBody,
            admin = true,
            idempotencyKey = "property-variation-replay",
        )
        assertEquals(HttpStatusCode.Created, propertyVariation.status, propertyVariation.bodyAsText())
        assertEquals(propertyVariation.status, replayedPropertyVariation.status)
        assertEquals(propertyVariation.bodyAsText(), replayedPropertyVariation.bodyAsText())

        val created = post(
            "/api/design-systems/catalog/property-platform-params",
            """{"propertyId":"$property","platform":"xml","name":"sd_textColor","deprecated":true,""" +
                """"deprecatedMessage":"Use android:textColor"}""",
            admin = true,
            idempotencyKey = "property-platform-param-replay",
        )
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val replayed = post(
            "/api/design-systems/catalog/property-platform-params",
            """{"propertyId":"$property","platform":"xml","name":"sd_textColor","deprecated":true,""" +
                """"deprecatedMessage":"Use android:textColor"}""",
            admin = true,
            idempotencyKey = "property-platform-param-replay",
        )
        assertEquals(created.status, replayed.status)
        assertEquals(created.bodyAsText(), replayed.bodyAsText())
        val alias = id(created.bodyAsText())
        assertTrue(
            json.parseToJsonElement(created.bodyAsText()).jsonObject.getValue("deprecated").jsonPrimitive.boolean,
        )
        assertEquals("Use android:textColor", field(created.bodyAsText(), "deprecatedMessage"))

        val plain = post(
            "/api/design-systems/catalog/property-platform-params",
            """{"propertyId":"$property","platform":"xml","name":"android:textColor"}""",
            admin = true,
        )
        assertEquals(HttpStatusCode.Created, plain.status, plain.bodyAsText())
        val plainBody = json.parseToJsonElement(plain.bodyAsText()).jsonObject
        assertFalse(plainBody.getValue("deprecated").jsonPrimitive.boolean)
        assertTrue(plainBody.getValue("deprecatedMessage") is JsonNull)

        val clearedMessage = patch(
            "/api/design-systems/catalog/property-platform-params/$alias",
            """{"deprecated":false,"deprecatedMessage":null}""",
        )
        assertEquals(HttpStatusCode.OK, clearedMessage.status, clearedMessage.bodyAsText())
        assertTrue(
            json.parseToJsonElement(clearedMessage.bodyAsText()).jsonObject.getValue("deprecatedMessage") is JsonNull,
        )

        val emptyMessage =
            patch(
                "/api/design-systems/catalog/property-platform-params/$alias",
                """{"deprecated":true,"deprecatedMessage":""}""",
            )
        assertEquals("", field(emptyMessage.bodyAsText(), "deprecatedMessage"))

        val messageWithoutMark = patch(
            "/api/design-systems/catalog/property-platform-params/$alias",
            """{"deprecated":false,"deprecatedMessage":"still here"}""",
        )
        assertTrue(messageWithoutMark.status.value >= 400, "a message without the mark violates the check constraint")

        val foreign = post(
            "/api/design-systems/catalog/property-platform-params",
            """{"propertyId":"$property","platform":"web","name":"x"}""",
            admin = true,
        )
        assertTrue(foreign.status.value >= 400, "an alias of another platform must be rejected: ${foreign.status}")
        assertEquals(2, count("property_platform_params WHERE property_id = '$property'"))
    }

    @Test
    fun `property value fields accept explicit null`() = withService {
        val designSystem =
            id(post("/api/design-systems", """{"name":"nulls","projectName":"nulls"}""", owner = true).bodyAsText())
        val component =
            id(
                post(
                    "/api/design-systems/catalog/components",
                    """{"name":"Chip","platform":"web"}""",
                    admin = true,
                ).bodyAsText(),
            )
        val background = id(
            post(
                "/api/design-systems/catalog/properties",
                """{"componentId":"$component","name":"background","type":"color"}""",
                admin = true,
            ).bodyAsText(),
        )
        val focus = id(
            post(
                "/api/design-systems/catalog/properties",
                """{"componentId":"$component","name":"focusColor","type":"color"}""",
                admin = true,
            ).bodyAsText(),
        )
        post(
            "/api/design-systems/$designSystem/design-system-components",
            """{"componentId":"$component"}""",
            editor = true,
        )
        val appearance = id(
            post(
                "/api/design-systems/$designSystem/appearances",
                """{"componentId":"$component","name":"default"}""",
                owner = true,
            ).bodyAsText(),
        )
        val variation = id(
            post(
                "/api/design-systems/$designSystem/variations",
                """{"componentId":"$component","name":"view"}""",
                admin = true,
            ).bodyAsText(),
        )
        post(
            "/api/design-systems/$designSystem/property-variations",
            """{"propertyId":"$background","variationId":"$variation"}""",
            admin = true,
        )
        val style = id(
            post(
                "/api/design-systems/$designSystem/styles",
                """{"variationId":"$variation","name":"accent"}""",
                admin = true,
            ).bodyAsText(),
        )
        val tokenResponse = post(
            "/api/design-systems/$designSystem/tokens",
            """{"name":"integration.null.accent","type":"color"}""",
            owner = true,
        )
        assertEquals(HttpStatusCode.Created, tokenResponse.status, tokenResponse.bodyAsText())
        val token = id(tokenResponse.bodyAsText())
        val stateSet =
            id(post("/api/design-systems/catalog/state-sets/resolve", """{"stateIds":[]}""", admin = true).bodyAsText())

        // Клиент передаёт неиспользуемые поля значения как null: при создании это «не задано».
        val created = post(
            "/api/design-systems/$designSystem/variation-property-values",
            """{"propertyId":"$background","styleId":"$style","appearanceId":"$appearance",""" +
                """"tokenId":"$token","value":null,"adjustment":null,"stateSetId":"$stateSet"}""",
            editor = true,
        )
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        assertEquals(token, field(created.bodyAsText(), "tokenId"))
        val path = "/api/design-systems/$designSystem/variation-property-values/${id(created.bodyAsText())}"

        // В изменении null очищает поле: значение переходит с токена на сырое.
        val raw = patch(path, """{"tokenId":null,"value":"#ffffff","adjustment":null}""")
        assertEquals(HttpStatusCode.OK, raw.status, raw.bodyAsText())
        assertEquals("null", field(raw.bodyAsText(), "tokenId"))
        assertEquals("#ffffff", field(raw.bodyAsText(), "value"))

        // Поле, которого нет в теле, остаётся прежним.
        val adjusted = patch(path, """{"adjustment":"0.5"}""")
        assertEquals(HttpStatusCode.OK, adjusted.status, adjusted.bodyAsText())
        assertEquals("#ffffff", field(adjusted.bodyAsText(), "value"))
        assertEquals("0.5", field(adjusted.bodyAsText(), "adjustment"))

        val tokenAgain = patch(path, """{"tokenId":"$token","value":null,"adjustment":null}""")
        assertEquals(HttpStatusCode.OK, tokenAgain.status, tokenAgain.bodyAsText())
        assertEquals(token, field(tokenAgain.bodyAsText(), "tokenId"))
        assertEquals("null", field(tokenAgain.bodyAsText(), "value"))
        assertEquals("null", field(tokenAgain.bodyAsText(), "adjustment"))

        assertEquals(HttpStatusCode.BadRequest, patch(path, """{"stateSetId":null}""").status)

        // Изменение не может оставить запись без токена и значения: пустое значение удаляют, а не очищают.
        val emptied = patch(path, """{"tokenId":null,"value":null}""")
        assertEquals(HttpStatusCode.UnprocessableEntity, emptied.status, emptied.bodyAsText())
        assertTrue(emptied.bodyAsText().contains("property_value_empty"), emptied.bodyAsText())
        assertEquals(token, field(get(path).bodyAsText(), "tokenId"))

        val invariant = post(
            "/api/design-systems/$designSystem/invariant-property-values",
            """{"propertyId":"$focus","componentId":"$component",""" +
                """"appearanceId":"$appearance","tokenId":"$token","value":null,"alpha":null,""" +
                """"adjustment":null,"stateSetId":"$stateSet"}""",
            editor = true,
        )
        assertEquals(HttpStatusCode.Created, invariant.status, invariant.bodyAsText())
        val invariantPath = "/api/design-systems/$designSystem/invariant-property-values/${id(invariant.bodyAsText())}"
        val invariantRaw = patch(invariantPath, """{"tokenId":null,"value":"#000000","adjustment":null}""")
        assertEquals(HttpStatusCode.OK, invariantRaw.status, invariantRaw.bodyAsText())
        assertEquals("null", field(invariantRaw.bodyAsText(), "tokenId"))
        assertEquals("#000000", field(invariantRaw.bodyAsText(), "value"))
        assertEquals(HttpStatusCode.BadRequest, patch(invariantPath, """{"stateSetId":null}""").status)
        assertEquals(
            HttpStatusCode.UnprocessableEntity,
            patch(invariantPath, """{"tokenId":null,"value":null}""").status,
        )
    }

    @Test
    fun `state set resolution replays the original status and body`() = withService {
        val state = post(
            "/api/design-systems/catalog/states",
            """{"name":"replay-state"}""",
            admin = true,
        )
        assertEquals(HttpStatusCode.Created, state.status, state.bodyAsText())
        val body = """{"stateIds":["${id(state.bodyAsText())}"]}"""
        val first = post(
            "/api/design-systems/catalog/state-sets/resolve",
            body,
            admin = true,
            idempotencyKey = "state-set-replay",
        )
        val replay = post(
            "/api/design-systems/catalog/state-sets/resolve",
            body,
            admin = true,
            idempotencyKey = "state-set-replay",
        )

        assertEquals(HttpStatusCode.Created, first.status, first.bodyAsText())
        assertEquals(first.status, replay.status)
        assertEquals(first.bodyAsText(), replay.bodyAsText())
    }

    @Test
    fun `component config is read written and exported per platform`() = withService {
        val designSystem =
            id(post("/api/design-systems", """{"name":"alpha","projectName":"alpha"}""", owner = true).bodyAsText())
        val web =
            id(
                post(
                    "/api/design-systems/catalog/components",
                    """{"name":"Button","platform":"web"}""",
                    admin = true,
                ).bodyAsText(),
            )
        val compose =
            id(
                post(
                    "/api/design-systems/catalog/components",
                    """{"name":"Button","platform":"compose"}""",
                    admin = true,
                ).bodyAsText(),
            )
        for (component in listOf(web, compose)) {
            post(
                "/api/design-systems/catalog/properties",
                """{"componentId":"$component","name":"shape","type":"value"}""",
                admin = true,
            )
        }
        post(
            "/api/design-systems/$designSystem/versions",
            """{"version":"1.0.0","snapshot":{},"publicationStatus":"published"}""",
            owner = true,
        )

        val withoutPlatform =
            post(
                "/api/design-systems/$designSystem/component-config/import",
                importBody(designSystem, platform = null),
                editor = true,
            )
        assertEquals(HttpStatusCode.BadRequest, withoutPlatform.status)
        val wrongPlatform =
            post(
                "/api/design-systems/$designSystem/component-config/import",
                importBody(designSystem, platform = "android"),
                editor = true,
            )
        assertEquals(HttpStatusCode.BadRequest, wrongPlatform.status)

        val imported =
            post(
                "/api/design-systems/$designSystem/component-config/import",
                importBody(designSystem, platform = "compose"),
                editor = true,
            )
        assertEquals(HttpStatusCode.OK, imported.status, imported.bodyAsText())
        assertEquals("1", field(imported.bodyAsText(), "created"))
        assertEquals(1, count("appearances WHERE component_id = '$compose'"))
        assertEquals(0, count("appearances WHERE component_id = '$web'"))

        val missingPlatformRead =
            get(
                "/api/design-systems/$designSystem/component-config?ds=alpha&version=1.0.0&appearance=default&component=Button",
            )
        assertEquals(HttpStatusCode.BadRequest, missingPlatformRead.status)
        val composeRead = get(
            "/api/design-systems/$designSystem/component-config?ds=alpha&version=1.0.0&appearance=default&component=Button&platform=compose",
        )
        assertEquals(HttpStatusCode.OK, composeRead.status, composeRead.bodyAsText())
        val webRead =
            get(
                "/api/design-systems/$designSystem/component-config?ds=alpha&version=1.0.0&appearance=default&component=Button&platform=web",
            )
        assertEquals(HttpStatusCode.NotFound, webRead.status)

        val noNative =
            post(
                "/api/design-systems/$designSystem/component-config/import",
                importBody(designSystem, platform = "ios"),
                editor = true,
            )
        assertEquals(HttpStatusCode.OK, noNative.status, noNative.bodyAsText())
        val rejected = json.parseToJsonElement(noNative.bodyAsText()).jsonObject.getValue("rejected").jsonArray
        assertEquals(1, rejected.size)
        assertTrue(rejected.single().jsonObject.getValue("reason").jsonPrimitive.content.contains("platform 'ios'"))

        val exportedCompose = post(
            "/api/design-systems/$designSystem/component-config/export",
            """{"platform":"compose"}""",
            viewer = true,
        )
        val exportedWeb = post(
            "/api/design-systems/$designSystem/component-config/export",
            """{"platform":"web"}""",
            viewer = true,
        )
        val exportedWithoutPlatform = post(
            "/api/design-systems/$designSystem/component-config/export",
            """{}""",
            viewer = true,
        )
        assertEquals(1, exportedCompose.entries())
        assertEquals(0, exportedWeb.entries())
        assertEquals(HttpStatusCode.BadRequest, exportedWithoutPlatform.status)
        assertEquals(null, queryNullable("SELECT to_regclass('public.design_system_changes')"))
    }

    @Test
    fun `a hidden component stays readable leaves the export and is restored by its previous link`() = withService {
        val designSystem =
            id(
                post(
                    "/api/design-systems",
                    """{"name":"hidden","projectName":"hidden"}""",
                    owner = true,
                ).bodyAsText(),
            )
        val compose =
            id(
                post(
                    "/api/design-systems/catalog/components",
                    """{"name":"Button","platform":"compose"}""",
                    admin = true,
                ).bodyAsText(),
            )
        post(
            "/api/design-systems/catalog/properties",
            """{"componentId":"$compose","name":"shape","type":"value"}""",
            admin = true,
        )
        importFixtureCore(service.postgres)
        val linkBody = """{"componentId":"$compose"}"""
        val link =
            id(post("/api/design-systems/$designSystem/design-system-components", linkBody, editor = true).bodyAsText())
        val imported =
            post(
                "/api/design-systems/$designSystem/component-config/import",
                importBody(designSystem, platform = "compose"),
                editor = true,
            )
        assertEquals(HttpStatusCode.OK, imported.status, imported.bodyAsText())

        val repeated = post("/api/design-systems/$designSystem/design-system-components", linkBody, editor = true)
        assertEquals(link, id(repeated.bodyAsText()))
        val draft = query(
            "SELECT id FROM design_system_versions WHERE design_system_id = '$designSystem' AND status = 'draft'",
        )
        val revision = query("SELECT resolved_draft_revision('$draft'::uuid)")
        val published = post(
            "/api/design-systems/$designSystem/versions",
            """{"draftId":"$draft","draftRevision":$revision,"version":"1.0.0"}""",
            owner = true,
            idempotencyKey = "publish-hidden",
        )
        assertEquals(HttpStatusCode.Created, published.status, published.bodyAsText())

        val hidden = delete("/api/design-systems/$designSystem/design-system-components/$link")
        assertTrue(hidden.status.isSuccess(), hidden.bodyAsText())
        val links = get("/api/design-systems/$designSystem/design-system-components").bodyAsText()
        assertFalse(links.contains(link), links)
        assertTrue(
            get("/api/design-systems/catalog/components").bodyAsText().contains(compose),
            "a hidden component must stay readable",
        )
        val appearances = get("/api/design-systems/$designSystem/appearances").bodyAsText()
        assertTrue(appearances.contains(compose), appearances)
        val exportBody = """{"platform":"compose"}"""
        assertEquals(
            0,
            post("/api/design-systems/$designSystem/component-config/export", exportBody, viewer = true).entries(),
        )

        val restored = post("/api/design-systems/$designSystem/design-system-components", linkBody, editor = true)
        assertEquals(HttpStatusCode.Created, restored.status, restored.bodyAsText())
        assertEquals(link, id(restored.bodyAsText()))
        assertEquals(
            1,
            post("/api/design-systems/$designSystem/component-config/export", exportBody, viewer = true).entries(),
        )

        assertTrue(delete("/api/design-systems/$designSystem/design-system-components/$link").status.isSuccess())
        val reimported =
            post(
                "/api/design-systems/$designSystem/component-config/import",
                importBody(designSystem, platform = "compose"),
                editor = true,
            )
        assertEquals(HttpStatusCode.OK, reimported.status, reimported.bodyAsText())
        assertEquals(1, count("design_system_components WHERE id = '$link'"))
        assertTrue(get("/api/design-systems/$designSystem/design-system-components").bodyAsText().contains(link))
    }

    @Test
    fun `a link without published history is removed and created again`() = withService {
        val designSystem =
            id(post("/api/design-systems", """{"name":"draft","projectName":"draft"}""", owner = true).bodyAsText())
        val compose =
            id(
                post(
                    "/api/design-systems/catalog/components",
                    """{"name":"Button","platform":"compose"}""",
                    admin = true,
                ).bodyAsText(),
            )
        post(
            "/api/design-systems/catalog/properties",
            """{"componentId":"$compose","name":"shape","type":"value"}""",
            admin = true,
        )
        importFixtureCore(service.postgres)
        val linkBody = """{"componentId":"$compose"}"""
        val link =
            id(post("/api/design-systems/$designSystem/design-system-components", linkBody, editor = true).bodyAsText())
        post(
            "/api/design-systems/$designSystem/appearances",
            """{"componentId":"$compose","name":"default"}""",
            owner = true,
        )

        assertTrue(delete("/api/design-systems/$designSystem/design-system-components/$link").status.isSuccess())
        assertEquals(0, count("design_system_components WHERE id = '$link'"))
        assertTrue(
            get("/api/design-systems/catalog/components").bodyAsText().contains(compose),
            "a hidden component must stay readable",
        )

        val restored = post("/api/design-systems/$designSystem/design-system-components", linkBody, editor = true)
        assertEquals(HttpStatusCode.Created, restored.status, restored.bodyAsText())
    }

    @Test
    fun `dependencies of hidden components stay readable`() = withService {
        val designSystem =
            id(
                post(
                    "/api/design-systems",
                    """{"name":"deps","projectName":"deps"}""",
                    owner = true,
                ).bodyAsText(),
            )
        val group =
            id(
                post(
                    "/api/design-systems/catalog/components",
                    """{"name":"AvatarGroup","platform":"compose"}""",
                    admin = true,
                ).bodyAsText(),
            )
        val avatar =
            id(
                post(
                    "/api/design-systems/catalog/components",
                    """{"name":"Avatar","platform":"compose"}""",
                    admin = true,
                ).bodyAsText(),
            )
        val links = listOf(group, avatar).map { component ->
            val link = id(
                post(
                    "/api/design-systems/$designSystem/design-system-components",
                    """{"componentId":"$component"}""",
                    editor = true,
                ).bodyAsText(),
            )
            post(
                "/api/design-systems/$designSystem/appearances",
                """{"componentId":"$component","name":"default"}""",
                owner = true,
            )
            link
        }
        val dependency = post(
            "/api/design-systems/catalog/component-deps",
            """{"parentId":"$group","childId":"$avatar","type":"compose"}""",
            admin = true,
        )
        assertTrue(dependency.status.isSuccess(), dependency.bodyAsText())

        links.forEach { link ->
            assertTrue(
                delete("/api/design-systems/$designSystem/design-system-components/$link").status.isSuccess(),
            )
        }

        val dependencies = get("/api/design-systems/catalog/component-deps").bodyAsText()
        assertTrue(dependencies.contains(group) && dependencies.contains(avatar), dependencies)
    }

    @Test
    fun `components are added from templates into a design system created without components`() = withService {
        val designSystem =
            id(
                post(
                    "/api/design-systems",
                    """{"name":"templates","projectName":"templates"}""",
                    owner = true,
                ).bodyAsText(),
            )
        assertEquals(0, count("design_system_components WHERE design_system_id = '$designSystem'"))
        val ids = ComponentSeedFixture.seed(
            service.postgres.jdbcUrl,
            service.postgres.username,
            service.postgres.password,
        )

        val templates = json.parseToJsonElement(
            get("/api/design-systems/catalog/component-templates").bodyAsText(),
        ).jsonArray
        assertEquals(ids.size, templates.size)
        val groupTemplate = templates.single { it.jsonObject.getValue("name").jsonPrimitive.content == "AvatarGroup" }
        assertTrue(
            groupTemplate.jsonObject.getValue("dependsOn").jsonArray
                .any { it.jsonPrimitive.content == ids.getValue("Avatar").toString() },
        )

        val add = { componentId: Any ->
            """{"componentId":"$componentId","fromTemplate":true}"""
        }
        val added =
            post(
                "/api/design-systems/$designSystem/design-system-components",
                add(ids.getValue("AvatarGroup")),
                editor = true,
            )
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())
        val links = get("/api/design-systems/$designSystem/design-system-components").bodyAsText()
        assertTrue(
            links.contains(ids.getValue("AvatarGroup").toString()) && links.contains(ids.getValue("Avatar").toString()),
        )
        val appearances = "appearances WHERE design_system_id = '$designSystem'"
        val seeded = count(appearances)
        assertTrue(seeded > 0)

        val repeated =
            post(
                "/api/design-systems/$designSystem/design-system-components",
                add(ids.getValue("AvatarGroup")),
                editor = true,
            )
        assertEquals(HttpStatusCode.Created, repeated.status, repeated.bodyAsText())
        assertEquals(id(added.bodyAsText()), id(repeated.bodyAsText()))
        assertEquals(seeded, count(appearances))

        assertTrue(
            delete(
                "/api/design-systems/$designSystem/design-system-components/${id(added.bodyAsText())}",
            ).status.isSuccess(),
        )
        val restored =
            post(
                "/api/design-systems/$designSystem/design-system-components",
                add(ids.getValue("AvatarGroup")),
                editor = true,
            )
        assertEquals(HttpStatusCode.Created, restored.status, restored.bodyAsText())
        assertEquals(seeded, count(appearances), "a hidden component keeps its configuration")

        val card = ids.getValue("Card").toString()
        val cardAdded = post("/api/design-systems/$designSystem/design-system-components", add(card), editor = true)
        assertEquals(HttpStatusCode.Created, cardAdded.status, cardAdded.bodyAsText())
        assertMissingTemplateAxisRejected(designSystem, card)
        val linkChange = json.parseToJsonElement(get("/api/design-systems/$designSystem/changes").bodyAsText())
            .jsonArray.map { it.jsonObject }
            .single {
                it.getValue("entityType").jsonPrimitive.content == "design-system-component" &&
                    it.getValue("entityId").jsonPrimitive.content == id(cardAdded.bodyAsText())
            }
        val command = requireNotNull(
            journalGroupRevertCommand(designSystem, linkChange) { path ->
                json.parseToJsonElement(get(path).bodyAsText()).jsonObject
            },
        )
        val reverted = service.builder.client.post(command.path) {
            actor(admin = false, owner = true, editor = false, viewer = false)
            header("Idempotency-Key", "revert-card")
            contentType(ContentType.Application.Json)
            setBody(command.body)
        }
        assertEquals(HttpStatusCode.OK, reverted.status, reverted.bodyAsText())
        assertFalse(
            get("/api/design-systems/$designSystem/design-system-components").bodyAsText().contains(card),
            "the reverted addition is gone",
        )
        assertEquals(seeded, count(appearances), "the whole template configuration is reverted")

        val compose =
            id(
                post(
                    "/api/design-systems/catalog/components",
                    """{"name":"Badge","platform":"compose"}""",
                    admin = true,
                ).bodyAsText(),
            )
        val withoutTemplate =
            post("/api/design-systems/$designSystem/design-system-components", add(compose), editor = true)
        assertEquals(HttpStatusCode.Created, withoutTemplate.status, withoutTemplate.bodyAsText())
        assertTrue(
            count("appearances WHERE component_id = '$compose' AND design_system_id = '$designSystem'") > 0,
            "a selected native Core component gets an empty editable appearance without a preview",
        )

        val roundCircle = query(
            "SELECT token_id FROM token_revisions " +
                "WHERE design_system_id = '$designSystem' AND name = 'round.circle' LIMIT 1",
        )
        assertTrue(delete("/api/design-systems/$designSystem/tokens/$roundCircle").status.isSuccess())
        val withoutToken =
            post(
                "/api/design-systems/$designSystem/design-system-components",
                add(ids.getValue("Badge")),
                editor = true,
            )
        assertEquals(HttpStatusCode.UnprocessableEntity, withoutToken.status, withoutToken.bodyAsText())
        assertTrue(withoutToken.bodyAsText().contains("round.circle"), withoutToken.bodyAsText())
        assertEquals(
            0,
            count("appearances WHERE design_system_id = '$designSystem' AND component_id = '${ids.getValue("Badge")}'"),
        )
    }

    @Test
    fun `a template value skipped for a property missing in Core does not require its token`() = withService {
        val designSystem =
            id(
                post(
                    "/api/design-systems",
                    """{"name":"skipped","projectName":"skipped"}""",
                    owner = true,
                ).bodyAsText(),
            )
        val ids = ComponentSeedFixture.seed(
            service.postgres.jdbcUrl,
            service.postgres.username,
            service.postgres.password,
            omit = setOf("Divider" to "background"),
        )
        // Токен нужен шаблону `Divider` только для значения `background`, которого нет в Core.
        val token = query(
            "SELECT token_id FROM token_revisions " +
                "WHERE design_system_id = '$designSystem' AND name = 'surface.on-dark.transparent-tertiary' LIMIT 1",
        )
        assertTrue(delete("/api/design-systems/$designSystem/tokens/$token").status.isSuccess())
        val divider = ids.getValue("Divider")
        val added = post(
            "/api/design-systems/$designSystem/design-system-components",
            """{"componentId":"$divider","fromTemplate":true}""",
            editor = true,
        )
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())
        assertTrue(count("appearances WHERE design_system_id = '$designSystem' AND component_id = '$divider'") > 0)
        assertTrue(
            count(
                "invariant_property_values v JOIN appearances a ON a.id = v.appearance_id " +
                    "WHERE a.design_system_id = '$designSystem' AND a.component_id = '$divider'",
            ) +
                count(
                    "variation_property_values v JOIN appearances a ON a.id = v.appearance_id " +
                        "WHERE a.design_system_id = '$designSystem' AND a.component_id = '$divider'",
                ) > 0,
            "the template is written without the skipped value",
        )
    }

    @Test
    fun `a component linked only in another project stays unreadable`() = withService {
        val designSystem =
            id(
                post(
                    "/api/design-systems",
                    """{"name":"foreign","projectName":"foreign"}""",
                    owner = true,
                ).bodyAsText(),
            )
        val component =
            id(
                post(
                    "/api/design-systems/catalog/components",
                    """{"name":"Toast","platform":"compose"}""",
                    admin = true,
                ).bodyAsText(),
            )
        execute("UPDATE design_systems SET project_id = 'project-b' WHERE id = '$designSystem'")
        execute(
            "INSERT INTO design_system_components (design_system_id, component_id) " +
                "VALUES ('$designSystem', '$component')",
        )

        assertFalse(get("/api/design-systems/catalog/components").bodyAsText().contains(component))
    }

    @Test
    fun `a repeated state in one property collapses to the last value`() = withService {
        val designSystem =
            id(post("/api/design-systems", """{"name":"beta","projectName":"beta"}""", owner = true).bodyAsText())
        val component =
            id(
                post(
                    "/api/design-systems/catalog/components",
                    """{"name":"Button","platform":"compose"}""",
                    admin = true,
                ).bodyAsText(),
            )
        post(
            "/api/design-systems/catalog/properties",
            """{"componentId":"$component","name":"color","type":"color"}""",
            admin = true,
        )
        val body = importBody(designSystem, platform = "compose").replace(
            """"shape":{"type":"value","value":{"radius":8}}""",
            """"color":{"type":"color","default":"a","states":[""" +
                """{"state":["hovered"],"value":"b"},{"state":["hovered"],"value":"c"}]}""",
        )
        val imported = post("/api/design-systems/$designSystem/component-config/import", body, editor = true)
        assertEquals(HttpStatusCode.OK, imported.status, imported.bodyAsText())
        assertEquals("1", field(imported.bodyAsText(), "created"))
        assertEquals(2, count("invariant_property_values"))
    }

    @Test
    fun `declared cross-axis coordinates are stored in a canonical order whatever the order of the entries`() =
        withService {
            val designSystem = id(
                post("/api/design-systems", """{"name":"gamma","projectName":"gamma"}""", owner = true).bodyAsText(),
            )
            val component =
                id(
                    post(
                        "/api/design-systems/catalog/components",
                        """{"name":"Button","platform":"compose"}""",
                        admin = true,
                    ).bodyAsText(),
                )
            post(
                "/api/design-systems/catalog/properties",
                """{"componentId":"$component","name":"gap","type":"value"}""",
                admin = true,
            )
            fun entry(
                size: String,
            ) = """{"name":"default","targets":[{"properties":[{"id":"size","value":"$size"}]}],""" +
                """"properties":{"gap":{"type":"value","value":1}}}"""

            fun body(first: String, second: String) = importBody(designSystem, platform = "compose").replace(
                """"config":{"invariants":{"shape":{"type":"value","value":{"radius":8}}}}""",
                """"config":{"variations":[{"id":"size","name":"size","values":[{"name":"l"},{"name":"m"}]},""" +
                    """{"id":"view","name":"view","values":[${entry(first)},${entry(second)}]}]}""",
            )

            val members =
                "WITH combinations AS (SELECT * FROM (SELECT DISTINCT ON (appearance_combination_id) * " +
                    "FROM appearance_combination_revisions ORDER BY appearance_combination_id, " +
                    "version_sequence_number DESC) latest WHERE NOT deleted), " +
                    "members AS (SELECT * FROM (SELECT DISTINCT ON (appearance_combination_member_id) * " +
                    "FROM appearance_combination_member_revisions ORDER BY appearance_combination_member_id, " +
                    "version_sequence_number DESC) latest WHERE NOT deleted), " +
                    "styles_resolved AS (SELECT * FROM (SELECT DISTINCT ON (style_id) * FROM style_revisions " +
                    "ORDER BY style_id, version_sequence_number DESC) latest WHERE NOT deleted) " +
                    "SELECT string_agg(k, ';' ORDER BY p) FROM (SELECT combination.position AS p, " +
                    "(SELECT string_agg(style_revision.name, '+' ORDER BY member.position) " +
                    "FROM appearance_combination_members member_entity " +
                    "JOIN members member ON member.appearance_combination_member_id = member_entity.id " +
                    "JOIN styles_resolved style_revision ON style_revision.style_id = member.style_id " +
                    "WHERE member_entity.appearance_combination_id = combination_entity.id) AS k " +
                    "FROM appearance_combinations combination_entity JOIN combinations combination " +
                    "ON combination.appearance_combination_id = combination_entity.id) result"

            val first = post("/api/design-systems/$designSystem/component-config/import", body("l", "m"), editor = true)
            assertEquals(HttpStatusCode.OK, first.status, first.bodyAsText())
            assertTrue(count("appearance_combinations") > 0, first.bodyAsText())
            val stored = query(members)
            val again = post("/api/design-systems/$designSystem/component-config/import", body("m", "l"), editor = true)

            assertEquals("1", field(again.bodyAsText(), "unchanged"), again.bodyAsText())
            assertEquals(stored, query(members))
        }

    @Test
    fun `client managed journal routes are absent`() = withService {
        assertEquals(
            HttpStatusCode.NotFound,
            get("/api/design-systems/${java.util.UUID.randomUUID()}/design-system-changes", viewer = true).status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            get("/api/design-systems/${java.util.UUID.randomUUID()}/design-system-changes", viewer = true).status,
        )
    }

    @Test
    fun `import preserves values references states and platform parameters`() = withService {
        val ds = id(
            post(
                "/api/design-systems",
                """{"name":"identity","projectName":"identity"}""",
                owner = true,
            ).bodyAsText(),
        )
        val button = id(
            post(
                "/api/design-systems/catalog/components",
                """{"name":"Button","platform":"compose"}""",
                admin = true,
            ).bodyAsText(),
        )
        post("/api/design-systems/catalog/components", """{"name":"Icon","platform":"compose"}""", admin = true)
        val gap = id(
            post(
                "/api/design-systems/catalog/properties",
                """{"componentId":"$button","name":"gap","type":"value"}""",
                admin = true,
            ).bodyAsText(),
        )
        post(
            "/api/design-systems/catalog/properties",
            """{"componentId":"$button","name":"content","type":"component_style"}""",
            admin = true,
        )
        val alias = id(
            post(
                "/api/design-systems/catalog/property-platform-params",
                """{"propertyId":"$gap","platform":"compose","name":"gapAlias"}""",
                admin = true,
            ).bodyAsText(),
        )
        fun entry(values: String, reversed: Boolean): String {
            val hover = """{"state":["hovered"],"value":3}"""
            val pressed = """{"state":["pressed"],"value":4}"""
            val states = if (reversed) "$pressed,$hover" else "$hover,$pressed"
            val property = """{"type":"value","value":$values,"states":[$states]}"""
            return """{"componentName":"button","styleName":"default","config":{"invariants":{
                "gap":$property,"content":{"type":"component_style","value":"icon.small"}},
                "variations":[{"id":"size","name":"size","values":[{"name":"l","properties":{"gap":$property}}]},
                {"id":"view","name":"view","values":[{"name":"default","targets":[{"properties":[
                {"id":"size","value":"l"}]}],"properties":{"gap":$property}}]}]}}""".replace("\n", "")
        }
        val icon = """{"componentName":"icon","styleName":"icon","config":{"variations":[
            {"id":"size","name":"size","values":[{"name":"small"}]}]}}""".replace("\n", "")
        fun body(vararg entries: String) = """{"platform":"compose","dryRun":false,
            "meta":{"name":"fixture","source":"test"},"components":[${entries.joinToString(",")}] }"""
        suspend fun load(
            value: String,
        ) = post("/api/design-systems/$ds/component-config/import", value, editor = true).also {
            assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText())
        }
        val initial = body(entry("[1,2]", false), icon)
        val report = load(initial)
        assertEquals("2", field(report.bodyAsText(), "created"), report.bodyAsText())
        assertEquals(
            "[]",
            json.parseToJsonElement(report.bodyAsText()).jsonObject["unresolvedComponentStyles"].toString(),
        )
        val values = get("/api/design-systems/$ds/invariant-property-values")
        val stateValue = requireNotNull(
            json.parseToJsonElement(values.bodyAsText()).jsonArray.firstOrNull {
                it.jsonObject["value"]?.jsonPrimitive?.content == "3"
            },
        ) { values.bodyAsText() + " report=" + report.bodyAsText() }.jsonObject.getValue("id").jsonPrimitive.content
        val adjustment = post(
            "/api/design-systems/$ds/invariant-platform-param-adjustments",
            """{"ipvId":"$stateValue","platformParamId":"$alias","template":"a ${'$'}1"}""",
            editor = true,
        )
        assertEquals(HttpStatusCode.Created, adjustment.status, adjustment.bodyAsText())
        val draft = json.parseToJsonElement(get("/api/design-systems/$ds").bodyAsText()).jsonObject
        val published = post(
            "/api/design-systems/$ds/versions",
            """{"draftId":${draft.getValue("draftId")},""" +
                """"draftRevision":${draft.getValue("draftRevision")},"version":"1.0.0"}""",
            owner = true,
            idempotencyKey = "identity-publication",
        )
        assertEquals(HttpStatusCode.Created, published.status, published.bodyAsText())
        val versionId = id(published.bodyAsText())
        val before = importedState(includeRevisions = true)
        load(initial)
        assertEquals(before, importedState(includeRevisions = true))
        val identities = importedState(includeRevisions = false)
        val changed = body(entry("[2,3]", true), icon)
        load(changed)
        assertEquals(identities, importedState(includeRevisions = false))
        val adjustmentPath = "/api/design-systems/$ds/invariant-platform-param-adjustments/${id(
            adjustment.bodyAsText(),
        )}"
        assertEquals(HttpStatusCode.OK, get(adjustmentPath).status)
        val valuePath = "/api/design-systems/$ds/invariant-property-values/$stateValue"
        assertEquals("1", field(get("$valuePath?versionId=$versionId").bodyAsText(), "position"))
        assertEquals("2", field(get(valuePath).bodyAsText(), "position"))
        val after = importedState(includeRevisions = true)
        load(changed)
        assertEquals(after, importedState(includeRevisions = true))
        execute(
            """
            CREATE FUNCTION fail_identity_import() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'}
            BEGIN
                IF NEW.value::jsonb = '[9,9]'::jsonb THEN RAISE EXCEPTION 'injected_import_failure'; END IF;
                RETURN NEW;
            END; ${'$'}${'$'};
            CREATE TRIGGER fail_identity_import BEFORE INSERT ON variation_property_value_revisions
            FOR EACH ROW EXECUTE FUNCTION fail_identity_import();
            """.trimIndent(),
        )
        val failed =
            post("/api/design-systems/$ds/component-config/import", body(entry("[9,9]", false), icon), editor = true)
        assertTrue(failed.status.value >= 400, failed.bodyAsText())
        assertEquals(after, importedState(includeRevisions = true))
        execute("DROP TRIGGER fail_identity_import ON variation_property_value_revisions")
        execute("DROP FUNCTION fail_identity_import()")
        val empty = """{"componentName":"button","styleName":"default","config":{}}"""
        load(body(entry("[2,3]", true), empty, icon))
        assertEquals("[]", get("/api/design-systems/$ds/invariant-property-values").bodyAsText())
        assertEquals(
            "0",
            query(
                "SELECT count(*) FROM (SELECT DISTINCT ON (component_style_reference_id) deleted " +
                    "FROM component_style_reference_revisions " +
                    "ORDER BY component_style_reference_id, version_sequence_number DESC) latest WHERE NOT deleted",
            ),
        )
        assertEquals(HttpStatusCode.OK, get("$valuePath?versionId=$versionId").status)
        assertEquals(HttpStatusCode.OK, get("$adjustmentPath?versionId=$versionId").status)
    }

    private fun importedState(includeRevisions: Boolean): List<String> {
        val stable = listOf(
            "appearances",
            "appearance_variations",
            "appearance_variation_values",
            "styles",
            "appearance_combinations",
            "appearance_combination_members",
            "invariant_property_values",
            "variation_property_values",
            "style_combinations",
            "style_combination_members",
            "component_style_references",
            "component_style_reference_styles",
            "invariant_platform_param_adjustments",
        )
        val revisions = listOf(
            "appearance_revisions",
            "appearance_variation_revisions",
            "appearance_variation_value_revisions",
            "style_revisions",
            "appearance_combination_revisions",
            "appearance_combination_member_revisions",
            "invariant_property_value_revisions",
            "variation_property_value_revisions",
            "style_combination_revisions",
            "style_combination_member_revisions",
            "component_style_reference_revisions",
            "component_style_reference_style_revisions",
            "invariant_platform_param_adjustment_revisions",
            "entity_edit_states",
            "entity_edit_paths",
            "draft_transaction_markers",
        )
        return (stable + if (includeRevisions) revisions else emptyList()).map { table ->
            query(
                "SELECT COALESCE(string_agg(to_jsonb(row)::text, ';' ORDER BY to_jsonb(row)::text), '') " +
                    "FROM $table row",
            )
        }
    }

    private suspend fun io.ktor.client.statement.HttpResponse.entries(): Int =
        json.parseToJsonElement(bodyAsText()).jsonObject.getValue("components").jsonArray.size

    private fun importBody(designSystemId: String, platform: String?) =
        """
        {
          ${platform?.let { "\"platform\":\"$it\"," } ?: ""}
          "meta":{"name":"fixture","source":"kotlin-test"},
          "dryRun":false,
          "components":[{
            "componentName":"button",
            "styleName":"default",
            "config":{"invariants":{"shape":{"type":"value","value":{"radius":8}}}}
          }]
        }
        """.trimIndent()

    // ── harness ────────────────────────────────────────────────────────────────────────────────────

    private class Service(val postgres: IsolatedPostgresDatabase, val builder: ApplicationTestBuilder)

    private lateinit var service: Service

    private fun withService(body: suspend ComponentPlatformHttpPostgresIntegrationTest.() -> Unit) {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication(postgres) {
                application { partialCatalogModule(configuration(postgres)) }
                service = Service(postgres, this)
                kotlinx.coroutines.runBlocking { body() }
            }
        }
    }

    private suspend fun post(
        path: String,
        body: String,
        admin: Boolean = false,
        owner: Boolean = false,
        editor: Boolean = false,
        viewer: Boolean = false,
        idempotencyKey: String? = null,
    ) = service.builder.client.post(path) {
        actor(admin, owner, editor, viewer)
        idempotencyKey?.let { header("Idempotency-Key", it) }
        contentType(ContentType.Application.Json)
        setBody(body)
    }.also { response ->
        if ((path.startsWith("/api/design-systems/catalog/") || path == "/api/design-systems") &&
            response.status.value < 300
        ) {
            importFixtureCore(service.postgres)
        }
    }

    private suspend fun patch(path: String, body: String) = service.builder.client.patch(path) {
        actor(admin = true, owner = false, editor = false, viewer = false)
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun delete(path: String) = service.builder.client.delete(path) {
        actor(admin = false, owner = true, editor = false, viewer = false)
    }

    private suspend fun get(path: String, viewer: Boolean = true) = service.builder.client.get(path) {
        actor(admin = false, owner = false, editor = false, viewer = viewer)
    }

    private fun HttpRequestBuilder.actor(admin: Boolean, owner: Boolean, editor: Boolean, viewer: Boolean) {
        val role = when {
            owner -> "owner"
            editor -> "editor"
            viewer -> "viewer"
            else -> "viewer"
        }
        header("X-Actor-Type", "user")
        header("X-User-Id", if (admin) "integration-admin" else "integration-user")
        header("X-Project-Id", if (admin) "global" else "project-a")
        if (!admin) header("X-Project-Role", role)
        header("X-System-Admin", admin.toString())
    }

    private fun configuration(postgres: IsolatedPostgresDatabase) = DsServiceConfiguration(
        port = 0,
        databaseUrl = postgres.jdbcUrl,
        databaseUser = postgres.username,
        databasePassword = postgres.password,
        databasePoolSize = 4,
        databaseConnectionTimeoutMs = 5_000,
        authorizationPolicyPath = null,
        runFlyway = true,
        adoptExistingSchema = false,
        expectedSchemaFingerprint = null,
    )

    private fun id(body: String): String = field(body, "id")

    private fun field(body: String, name: String): String =
        json.parseToJsonElement(
            body,
        ).jsonObject.getValue(name).let { if (it is JsonNull) "null" else it.jsonPrimitive.content }

    private fun assertMissingTemplateAxisRejected(owner: String, component: String) {
        DriverManager.getConnection(
            service.postgres.jdbcUrl,
            service.postgres.username,
            service.postgres.password,
        ).use { connection ->
            connection.autoCommit = false
            for (column in listOf("root_variation_id", "color_scheme_variation_id")) {
                try {
                    connection.createStatement().use { statement ->
                        assertTrue(
                            statement.executeUpdate(
                                "WITH removed AS (DELETE FROM appearance_revisions " +
                                    "WHERE appearance_id IN (SELECT id FROM appearances " +
                                    "WHERE design_system_id = '$owner' AND component_id = '$component') RETURNING *) " +
                                    "INSERT INTO appearance_revisions SELECT (jsonb_populate_record(" +
                                    "NULL::appearance_revisions, to_jsonb(removed) || " +
                                    "jsonb_build_object('$column', '${UUID.randomUUID()}'))).* FROM removed",
                            ) > 0,
                        )
                    }
                    assertEquals("23503", assertFailsWith<SQLException> { connection.commit() }.sqlState)
                } finally {
                    connection.rollback()
                }
            }
        }
    }

    private fun count(tableAndWhere: String): Int = query("SELECT count(*) FROM $tableAndWhere").toInt()

    private fun query(sql: String): String =
        DriverManager.getConnection(
            service.postgres.jdbcUrl,
            service.postgres.username,
            service.postgres.password,
        ).use {
            it.createStatement().use { statement ->
                statement.executeQuery(sql).use { rows ->
                    rows.next()
                    rows.getString(1)
                }
            }
        }

    private fun queryNullable(sql: String): String? =
        DriverManager.getConnection(
            service.postgres.jdbcUrl,
            service.postgres.username,
            service.postgres.password,
        ).use {
            it.createStatement().use { statement ->
                statement.executeQuery(sql).use { rows ->
                    rows.next()
                    rows.getString(1)
                }
            }
        }

    private fun execute(sql: String) {
        DriverManager.getConnection(
            service.postgres.jdbcUrl,
            service.postgres.username,
            service.postgres.password,
        ).use {
            it.createStatement().use { statement -> statement.execute(sql) }
        }
    }
}
