@file:Suppress("ktlint:standard:max-line-length")

package com.dsbuilder.ds.app

import com.dsbuilder.authorization.ProjectActorType
import com.dsbuilder.authorization.ProjectPrincipal
import com.dsbuilder.ds.components.data.ExposedAppearanceEditorRepository
import com.dsbuilder.ds.components.data.ExposedStateRepository
import com.dsbuilder.ds.components.domain.ComponentPropertyResolver
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.ModelReadTarget
import com.dsbuilder.ds.core.data.ExposedTransactionRunner
import com.dsbuilder.ds.core.data.PostgresTransactionFailureMapper
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.Database
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Операции редактора оформления: модель, оси, значения свойств, состояния, ссылки и конфигурации. */
@Suppress("LargeClass", "TooManyFunctions")
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class AppearanceEditorHttpPostgresIntegrationTest {
    private lateinit var selectedDesignSystemId: String
    private val json = Json { ignoreUnknownKeys = true }

    // ── модель и переименование ────────────────────────────────────────────────────────────────────

    @Test
    fun `resolved properties inherit base and selected axes with position priority`() = withService {
        val fixture = fixture()
        val background = property("background", "color")
        val height = property("height", "dimension")
        val editor = model(fixture.appearance)
        val viewStyle = styleOf(editor, "view", "default")
        val sizeStyle = styleOf(editor, "size", "a")
        val viewValue = valueOf(editor, "view", "default")
        val sizeValue = valueOf(editor, "size", "a")
        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, height, emptyList(), value = "24").status)
        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, height, listOf(sizeStyle), value = "32").status)
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, background, listOf(viewStyle), value = "red").status,
        )
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, background, listOf(sizeStyle), value = "blue").status,
        )

        val list = get("/api/design-systems/${fixture.ds}/appearances?componentId=${fixture.component}")
        assertEquals(HttpStatusCode.OK, list.status, list.bodyAsText())
        assertEquals(
            fixture.appearance,
            json.parseToJsonElement(list.bodyAsText()).jsonObject
                .getValue("items").jsonArray.single().jsonObject.string("id"),
        )
        val unfiltered = get("/api/design-systems/${fixture.ds}/appearances")
        assertEquals(HttpStatusCode.OK, unfiltered.status, unfiltered.bodyAsText())
        assertTrue(json.parseToJsonElement(unfiltered.bodyAsText()).jsonArray.isNotEmpty())
        assertEquals(
            list.bodyAsText(),
            get("/api/design-systems/${fixture.ds}/appearances?componentId=${fixture.component}").bodyAsText(),
        )

        val url = "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/resolved-properties"
        val base = get(url)
        assertEquals(HttpStatusCode.OK, base.status, base.bodyAsText())
        assertEquals("24", resolvedValue(base, height))
        val both = get("$url?selectedValueId=$viewValue&selectedValueId=$sizeValue")
        assertEquals(HttpStatusCode.OK, both.status, both.bodyAsText())
        assertEquals("32", resolvedValue(both, height))
        assertEquals("blue", resolvedValue(both, background))
        assertEquals(
            HttpStatusCode.BadRequest,
            get("$url?selectedValueId=$viewValue&selectedValueId=$viewValue").status,
        )
        assertEquals(HttpStatusCode.BadRequest, get("$url?selectedValueId=$MISSING_ID").status)
        val otherAppearance = duplicate(fixture.appearance, "button-alternative")
        val otherValue = valueOf(model(otherAppearance), "size", "a")
        assertEquals(HttpStatusCode.BadRequest, get("$url?selectedValueId=$otherValue").status)

        publish(fixture.ds)
        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, height, listOf(sizeStyle), value = "40").status)
        val historical = get("$url?version=2.0.0&selectedValueId=$viewValue&selectedValueId=$sizeValue")
        assertEquals(HttpStatusCode.OK, historical.status, historical.bodyAsText())
        assertEquals("32", resolvedValue(historical, height))
        assertEquals("40", resolvedValue(get("$url?selectedValueId=$viewValue&selectedValueId=$sizeValue"), height))
    }

    @Test
    fun `token references require every axis and preserve token and source ids`() = withService {
        val fixture = fixture()
        val fill = property("fill", "color")
        val token = id(
            post(
                "/api/design-systems/${fixture.ds}/tokens",
                """{"name":"surface","type":"color"}""",
            ).bodyAsText(),
        )
        val editor = model(fixture.appearance)
        val style = styleOf(editor, "size", "a")
        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, fill, listOf(style), token = token).status)
        val viewValue = valueOf(editor, "view", "default")
        val sizeValue = valueOf(editor, "size", "a")
        val url = "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/token-references"
        assertEquals(HttpStatusCode.BadRequest, get("$url?selectedValueId=$sizeValue").status)
        val complete = get("$url?selectedValueId=$viewValue&selectedValueId=$sizeValue")
        assertEquals(HttpStatusCode.OK, complete.status, complete.bodyAsText())
        val item = json.parseToJsonElement(complete.bodyAsText()).jsonObject
            .getValue("items").jsonArray.single().jsonObject
        assertEquals(token, item.string("tokenId"))
        assertEquals(fill, item.string("propertyId"))
        assertTrue(item.string("sourceId").isNotEmpty())
        assertTrue(item.string("usagePath").contains(fixture.appearance))

        publish(fixture.ds)
        val replacement = id(
            post(
                "/api/design-systems/${fixture.ds}/tokens",
                """{"name":"surface-new","type":"color"}""",
            ).bodyAsText(),
        )
        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, fill, listOf(style), token = replacement).status)
        val historical = get("$url?version=2.0.0&selectedValueId=$viewValue&selectedValueId=$sizeValue")
        assertEquals(HttpStatusCode.OK, historical.status, historical.bodyAsText())
        val oldToken = json.parseToJsonElement(historical.bodyAsText()).jsonObject
            .getValue("items").jsonArray.single().jsonObject.string("tokenId")
        assertEquals(token, oldToken)
    }

    @Test
    fun `composite resolution keeps one snapshot during concurrent edit`() = withService {
        val fixture = fixture()
        val height = property("height", "dimension")
        val background = property("background", "color")
        val fill = property("fill", "color")
        val oldToken =
            id(
                post(
                    "/api/design-systems/${fixture.ds}/tokens",
                    """{"name":"old","type":"color"}""",
                ).bodyAsText(),
            )
        val newToken =
            id(
                post(
                    "/api/design-systems/${fixture.ds}/tokens",
                    """{"name":"new","type":"color"}""",
                ).bodyAsText(),
            )
        val editor = model(fixture.appearance)
        val viewStyle = styleOf(editor, "view", "default")
        val sizeStyle = styleOf(editor, "size", "a")
        val viewAxis = axisOf(editor, "view")
        val sizeAxis = axisOf(editor, "size")
        val selectedIds = listOf(valueOf(editor, "view", "default"), valueOf(editor, "size", "a"))
            .map(UUID::fromString)
        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, height, listOf(sizeStyle), value = "32").status)
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, background, listOf(viewStyle), value = "red").status,
        )
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, background, listOf(sizeStyle), value = "blue").status,
        )
        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, fill, listOf(sizeStyle), token = oldToken).status)

        val postgres = service.postgres
        val database = Database.connect(postgres.jdbcUrl, user = postgres.username, password = postgres.password)
        val runner = ExposedTransactionRunner(database, PostgresTransactionFailureMapper())
        val context = DsRequestContext(
            ProjectPrincipal(ProjectActorType.USER, "integration-admin", "global", systemAdmin = true),
            "composite-snapshot",
        )
        val result = runner.readOnly(
            context,
            ModelReadTarget(ModelReadTarget.Kind.APPEARANCE, UUID.fromString(fixture.appearance)),
        ) { selected ->
            assertEquals(
                HttpStatusCode.OK,
                setValue(fixture.appearance, height, listOf(sizeStyle), value = "40").status,
            )
            assertEquals(
                HttpStatusCode.OK,
                setValue(fixture.appearance, fill, listOf(sizeStyle), token = newToken).status,
            )
            assertEquals(
                HttpStatusCode.OK,
                post(
                    "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/axis-order",
                    """{"axisIds":["$sizeAxis","$viewAxis"]}""",
                ).status,
            )
            val model = ExposedAppearanceEditorRepository(ExposedStateRepository()).model(
                selected.projectId,
                selected.globalAdmin,
                UUID.fromString(fixture.appearance),
                selected.versionId,
            )!!
            assertEquals(fixture.appearance, model.appearance.id.toString())
            assertEquals(listOf("view", "size"), model.axes.map { it.name })
            assertEquals(listOf(0, 1), model.axes.map { it.position })
            ComponentPropertyResolver.resolve(model, selectedIds).let { DsResult.Success(it) }
        }
        val snapshot = assertIs<ComponentPropertyResolver.Result.Success>(
            assertIs<DsResult.Success<ComponentPropertyResolver.Result>>(result).value,
        )
        assertEquals("32", snapshot.values.single { it.propertyId.toString() == height }.value)
        assertEquals("blue", snapshot.values.single { it.propertyId.toString() == background }.value)
        assertEquals(oldToken, snapshot.values.single { it.propertyId.toString() == fill }.tokenId.toString())
        val current = get(
            "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/resolved-properties" +
                "?selectedValueId=${selectedIds[0]}&selectedValueId=${selectedIds[1]}",
        )
        assertEquals("40", resolvedValue(current, height))
        assertEquals("red", resolvedValue(current, background))
        assertEquals(listOf("size", "view"), axisNames(model(fixture.appearance)))
        val currentValues = json.parseToJsonElement(
            current.bodyAsText(),
        ).jsonObject.getValue("propertyValues").jsonArray
        assertEquals(
            newToken,
            currentValues.map { it.jsonObject }.single { it.string("propertyId") == fill }.string("tokenId"),
        )
    }

    private suspend fun resolvedValue(response: HttpResponse, propertyId: String): String =
        json.parseToJsonElement(response.bodyAsText()).jsonObject.getValue("propertyValues").jsonArray
            .map { it.jsonObject }.single { it.string("propertyId") == propertyId }.string("value")

    @Test
    fun `the editor model reports axes locks revisions and the default configuration`() = withService {
        val fixture = fixture()
        val model = model(fixture.appearance)
        assertEquals("true", model.getValue("appearance").jsonObject.getValue("isDefault").jsonPrimitive.content)
        val axes = model.getValue("axes").jsonArray.map { it.jsonObject }
        assertEquals(listOf("view", "size"), axes.map { it.string("name") })
        assertEquals(listOf(true, false), axes.map { it.getValue("locked").jsonPrimitive.content.toBoolean() })
        assertEquals(listOf("a", "b"), axes[1].getValue("values").jsonArray.map { it.jsonObject.string("name") })
        assertNotNull(axes[1].getValue("revision").jsonPrimitive.content.toLongOrNull())
    }

    @Test
    fun `renaming an axis changes only its configuration and leaves catalog names and authored ids`() = withService {
        val fixture = fixture()
        val copy = duplicate(fixture.appearance, "button-copy")
        val size = axisOf(model(fixture.appearance), "size")
        val renamed =
            patch(
                "/api/design-systems/${fixture.ds}/appearance-variations/$size",
                """{"displayName":"scale"}""",
                base = 0,
            )
        assertEquals(HttpStatusCode.OK, renamed.status, renamed.bodyAsText())

        assertEquals(listOf("view", "scale"), axisNames(model(fixture.appearance)))
        assertEquals(listOf("view", "size"), axisNames(model(copy)))
        val catalogName = "SELECT name FROM $RESOLVED_VARIATIONS_TEST_SQL variations WHERE id = " +
            "(SELECT variation_id FROM appearance_variations WHERE id = '$size')"
        assertEquals("size", query(catalogName))
        assertTrue(renamed.headers["X-DS-Mutation-Metadata"].orEmpty().contains("appearance-variation"))
        assertEquals("/display_name", latestPaths(size))
        assertEquals(listOf("view", "scale"), exportedAxisNames(fixture.ds, "default"))
        assertEquals(listOf("view", "size"), exportedAxisNames(fixture.ds, "button-copy"))
    }

    @Test
    fun `the color scheme axis is locked and axis names stay distinct`() = withService {
        val fixture = fixture()
        val model = model(fixture.appearance)
        val view = axisOf(model, "view")
        val size = axisOf(model, "size")
        assertEquals(
            "axis_locked",
            code(
                patch("/api/design-systems/${fixture.ds}/appearance-variations/$view", """{"displayName":"scheme"}"""),
            ),
        )
        assertEquals("axis_locked", code(delete("/api/design-systems/${fixture.ds}/appearance-variations/$view")))
        val clash = patch("/api/design-systems/${fixture.ds}/appearance-variations/$size", """{"displayName":"VIEW"}""")
        assertEquals("axis_name_taken", code(clash))
        val onlyValue = valueOf(model, "view", "default")
        assertEquals(
            "axis_locked",
            code(delete("/api/design-systems/${fixture.ds}/appearance-variation-values/$onlyValue")),
        )
        val same = patch("/api/design-systems/${fixture.ds}/appearance-variations/$size", """{"displayName":"size"}""")
        assertEquals(HttpStatusCode.OK, same.status)
    }

    @Test
    fun `a value rename is local and an axis of a foreign design system is not renamed by a member`() = withService {
        val fixture = fixture()
        val copy = duplicate(fixture.appearance, "button-copy")
        val value = valueOf(model(fixture.appearance), "size", "a")
        val renamed =
            patch("/api/design-systems/${fixture.ds}/appearance-variation-values/$value", """{"displayName":"alpha"}""")
        assertEquals(HttpStatusCode.OK, renamed.status, renamed.bodyAsText())
        assertEquals(listOf("alpha", "b"), valueNames(model(fixture.appearance), "size"))
        assertEquals(listOf("a", "b"), valueNames(model(copy), "size"))
        val taken =
            patch("/api/design-systems/${fixture.ds}/appearance-variation-values/$value", """{"displayName":"B"}""")
        assertEquals("value_name_taken", code(taken))

        val variation = query("SELECT id FROM $RESOLVED_VARIATIONS_TEST_SQL variations WHERE name = 'size'")
        val denied = service.builder.client.patch("/api/design-systems/${fixture.ds}/variations/$variation") {
            actor(admin = false, role = "owner")
            contentType(ContentType.Application.Json)
            setBody("""{"name":"scale"}""")
        }
        // Дизайн-система фикстуры глобальная для проекта: участник проекта не пишет в её оси.
        assertTrue(
            denied.status == HttpStatusCode.Forbidden || denied.status == HttpStatusCode.NotFound,
            denied.bodyAsText(),
        )
        assertEquals("size", query("SELECT name FROM $RESOLVED_VARIATIONS_TEST_SQL variations WHERE id = '$variation'"))
    }

    @Test
    fun `renaming an axis of the catalog to a display name used in an appearance is rejected`() = withService {
        val fixture = fixture()
        val size = axisOf(model(fixture.appearance), "size")
        val displayed =
            patch(
                "/api/design-systems/${fixture.ds}/appearance-variations/$size",
                """{"displayName":"scale"}""",
                base = 0,
            )
        assertEquals(HttpStatusCode.OK, displayed.status, displayed.bodyAsText())
        val view = query("SELECT id FROM $RESOLVED_VARIATIONS_TEST_SQL variations WHERE name = 'view'")

        val clash = patch("/api/design-systems/${fixture.ds}/variations/$view", """{"name":"scale"}""")
        assertEquals(HttpStatusCode.Conflict, clash.status, clash.bodyAsText())
        assertEquals("view", query("SELECT name FROM $RESOLVED_VARIATIONS_TEST_SQL variations WHERE id = '$view'"))
    }

    // ── оси ────────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `an axis is added with values ordered and removed with its dependent values`() = withService {
        val fixture = fixture()
        val axesPath = "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/axes"
        val added = post(axesPath, """{"name":"shape","values":["square","round"],"position":1}""")
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())
        val axis = json.parseToJsonElement(added.bodyAsText()).jsonObject
        assertEquals("shape", axis.string("name"))
        assertEquals(listOf("view", "shape", "size"), axisNames(model(fixture.appearance)))
        assertEquals("axis_name_taken", code(post(axesPath, """{"name":"Shape"}""")))

        val shape = axis.string("id")
        val square = valueOf(model(fixture.appearance), "shape", "square")
        val round = valueOf(model(fixture.appearance), "shape", "round")
        val reordered = put("$axesPath/$shape/value-order", """{"valueIds":["$round","$square"]}""")
        assertEquals(HttpStatusCode.OK, reordered.status, reordered.bodyAsText())
        assertEquals(listOf("round", "square"), valueNames(model(fixture.appearance), "shape"))
        val ids = listOf("size", "shape", "view").map { axisOf(model(fixture.appearance), it) }
        val orderPath = "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/axis-order"
        val moved = post(orderPath, """{"axisIds":[${ids.joinToString(",") { "\"$it\"" }}]}""")
        assertEquals(HttpStatusCode.OK, moved.status, moved.bodyAsText())
        assertEquals(listOf("size", "shape", "view"), axisNames(model(fixture.appearance)))
        assertEquals("invalid_order", code(post(orderPath, """{"axisIds":["$shape"]}""")))

        val styleSquare = styleOf(model(fixture.appearance), "shape", "square")
        val padding = property("padding", "dimension")
        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, padding, listOf(styleSquare), value = "4").status)
        val removed = delete("$axesPath/$shape")
        assertEquals(HttpStatusCode.OK, removed.status, removed.bodyAsText())
        val count = json.parseToJsonElement(removed.bodyAsText()).jsonObject.getValue("removedDependents")
        assertEquals("1", count.jsonPrimitive.content)
        assertEquals(listOf("size", "view"), axisNames(model(fixture.appearance)))
        assertTrue(propertyValues(fixture.appearance).none { it.string("propertyName") == "padding" })
    }

    @Test
    fun `a value is added to an axis and removed with a default style cleared`() = withService {
        val fixture = fixture()
        val size = axisOf(model(fixture.appearance), "size")
        val valuesPath = "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/axes/$size/values"
        val added = post(valuesPath, """{"name":"c","position":0}""")
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())
        assertEquals(listOf("c", "a", "b"), valueNames(model(fixture.appearance), "size"))
        assertEquals("value_name_taken", code(post(valuesPath, """{"name":"C"}""")))
        val c = valueOf(model(fixture.appearance), "size", "c")
        val removed = delete("/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/axis-values/$c")
        assertEquals(HttpStatusCode.OK, removed.status, removed.bodyAsText())
        assertEquals(listOf("a", "b"), valueNames(model(fixture.appearance), "size"))
    }

    // ── значения свойств и состояния ───────────────────────────────────────────────────────────────

    @Test
    fun `a value is set for the base a style and a combination with ordered states`() = withService {
        val fixture = fixture()
        val padding = property("padding", "dimension")
        val model = model(fixture.appearance)
        val styleA = styleOf(model, "size", "a")
        val styleDefault = styleOf(model, "view", "default")

        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, padding, emptyList(), value = "1").status)
        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, padding, listOf(styleA), value = "2").status)
        val combination = setValue(fixture.appearance, padding, listOf(styleA, styleDefault), value = "3")
        assertEquals(HttpStatusCode.OK, combination.status, combination.bodyAsText())
        val kinds = propertyValues(fixture.appearance).map { it.string("kind") }
        assertEquals(listOf("combination", "invariant", "variation"), kinds.sorted())

        val pressed = setValue(fixture.appearance, padding, listOf(styleA), value = "5", states = listOf("pressed"))
        assertEquals(HttpStatusCode.OK, pressed.status, pressed.bodyAsText())
        val hovered = setValue(fixture.appearance, padding, listOf(styleA), value = "6", states = listOf("hovered"))
        assertEquals(HttpStatusCode.OK, hovered.status, hovered.bodyAsText())
        val stored = valuesOf(fixture.appearance, padding, styleA)
        assertEquals("2", stored.first { it.states().isEmpty() }.string("value"))
        assertEquals("5", stored.first { it.states() == listOf("pressed") }.string("value"))

        val orderPath = "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/state-order"
        val swapped = """{"propertyId":"$padding","styleIds":["$styleA"],"states":[["hovered"],["pressed"]]}"""
        val order = put(orderPath, swapped)
        assertEquals(HttpStatusCode.OK, order.status, order.bodyAsText())
        val ordered = valuesOf(fixture.appearance, padding, styleA).filter { it.states().isNotEmpty() }
            .sortedBy { it.getValue("position").jsonPrimitive.content.toInt() }
        assertEquals(listOf(listOf("hovered"), listOf("pressed")), ordered.map { it.states() })
        val partial = put(orderPath, """{"propertyId":"$padding","styleIds":["$styleA"],"states":[["hovered"]]}""")
        assertEquals("invalid_order", code(partial))

        val scope = "propertyId=$padding&styleIds=$styleA&states=pressed"
        val valuesPath = "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/property-values"
        val removed = service.builder.client.delete("$valuesPath?$scope") { actor() }
        assertEquals(HttpStatusCode.OK, removed.status, removed.bodyAsText())
        assertTrue(valuesOf(fixture.appearance, padding, styleA).none { it.states() == listOf("pressed") })
    }

    @Test
    fun `an unknown state a foreign scope and an incompatible type are rejected without changes`() = withService {
        val fixture = fixture()
        val padding = property("padding", "dimension")
        val fill = property("fill", "color")
        val styleA = styleOf(model(fixture.appearance), "size", "a")
        val unknown = setValue(fixture.appearance, padding, listOf(styleA), value = "1", states = listOf("levitating"))
        assertEquals("unknown_state", code(unknown))
        val foreign = setValue(fixture.appearance, padding, listOf(MISSING_ID), value = "1")
        assertEquals("invalid_scope", code(foreign))
        val mismatch = setValue(fixture.appearance, padding, listOf(styleA), value = "red", type = "typography")
        assertEquals("incompatible_value_type", code(mismatch))
        assertEquals("0", query("SELECT count(*) FROM variation_property_value_revisions"))
        val gradient = setValue(fixture.appearance, fill, listOf(styleA), value = "#fff", type = "gradient")
        assertEquals(HttpStatusCode.OK, gradient.status)
    }

    @Test
    fun `the editor write of a value checks the state set against the state support`() = withService {
        val fixture = fixture()
        val padding = property("padding", "dimension")
        val styleA = styleOf(model(fixture.appearance), "size", "a")
        declareSupport(padding, combinations = false, "hovered", "pressed")

        val hovered = setValue(fixture.appearance, padding, listOf(styleA), value = "1", states = listOf("hovered"))
        assertEquals(HttpStatusCode.OK, hovered.status, hovered.bodyAsText())
        val focused = setValue(fixture.appearance, padding, listOf(styleA), value = "2", states = listOf("focused"))
        assertEquals("states_not_supported", code(focused))
        val pair = listOf("hovered", "pressed")
        val both = setValue(fixture.appearance, padding, listOf(styleA), value = "3", states = pair)
        assertEquals("states_not_supported", code(both))
        val stored = valuesOf(fixture.appearance, padding, styleA).map { it.states() }.filter { it.isNotEmpty() }
        assertEquals(listOf(listOf("hovered")), stored)

        declareSupport(padding, combinations = true, "hovered", "pressed")
        val combined = setValue(fixture.appearance, padding, listOf(styleA), value = "4", states = pair)
        assertEquals(HttpStatusCode.OK, combined.status, combined.bodyAsText())
    }

    @Test
    fun `autosave routes check the state set on create and on an edit of an existing row`() = withService {
        val fixture = fixture()
        val fill = property("fill", "color")
        val path = "/api/design-systems/${fixture.ds}/invariant-property-values"
        fun body(stateSet: String) = """{"propertyId":"$fill","componentId":"${fixture.component}",""" +
            """"appearanceId":"${fixture.appearance}","value":"#fff","stateSetId":"$stateSet"}"""

        val hoveredSet = stateSet(commonState("hovered"))
        val created = post(path, body(hoveredSet))
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val row = id(created.bodyAsText())

        // The selected Core narrowed the support after the editor read the bundle.
        declareSupport(fill, combinations = false)
        assertEquals("states_not_supported", code(post(path, body(stateSet(commonState("pressed"))))))
        assertEquals("states_not_supported", code(patch("$path/$row", """{"value":"#000"}""")))
        assertEquals(HttpStatusCode.OK, delete("$path/$row").status)
    }

    @Test
    fun `a state of another component is rejected even without a declared support`() = withService {
        val fixture = fixture()
        val fill = property("fill", "color")
        val child = query("SELECT id FROM components WHERE name = 'Child'")
        val foreign = query("INSERT INTO states (component_id, name) VALUES ('$child', 'collapsed') RETURNING id")
        val response = post(
            "/api/design-systems/${fixture.ds}/invariant-property-values",
            """{"propertyId":"$fill","componentId":"${fixture.component}","appearanceId":"${fixture.appearance}",""" +
                """"value":"#fff","stateSetId":"${stateSet(foreign)}"}""",
        )
        assertEquals("state_not_in_component", code(response))
    }

    @Test
    fun `variation values check the state set on create and edit`() = withService {
        val fixture = fixture()
        val fill = property("fill", "color")
        val styleA = styleOf(model(fixture.appearance), "size", "a")
        val path = "/api/design-systems/${fixture.ds}/variation-property-values"
        fun body(stateSet: String) = """{"propertyId":"$fill","styleId":"$styleA",""" +
            """"appearanceId":"${fixture.appearance}","value":"#fff","stateSetId":"$stateSet"}"""
        declareSupport(fill, combinations = false, "hovered")

        val created = post(path, body(stateSet(commonState("hovered"))))
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        assertEquals("states_not_supported", code(post(path, body(stateSet(commonState("pressed"))))))

        val child = query("SELECT id FROM components WHERE name = 'Child'")
        val foreign = query("INSERT INTO states (component_id, name) VALUES ('$child', 'collapsed') RETURNING id")
        assertEquals("state_not_in_component", code(post(path, body(stateSet(foreign)))))

        declareSupport(fill, combinations = false)
        assertEquals("states_not_supported", code(patch("$path/${id(created.bodyAsText())}", """{"value":"#000"}""")))
    }

    @Test
    fun `a value stored in a shadow of a common state is found and edited by the common name`() = withService {
        val fixture = fixture()
        val fill = property("fill", "color")
        val shadow = query(
            "INSERT INTO states (component_id, name) VALUES ('${fixture.component}', 'disabled') RETURNING id",
        )
        declareSupport(fill, combinations = false, "disabled")
        val created = post(
            "/api/design-systems/${fixture.ds}/invariant-property-values",
            """{"propertyId":"$fill","componentId":"${fixture.component}","appearanceId":"${fixture.appearance}",""" +
                """"value":"#fff","stateSetId":"${stateSet(shadow)}"}""",
        )
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())

        val edited = setValue(fixture.appearance, fill, emptyList(), value = "#000", states = listOf("disabled"))
        assertEquals(HttpStatusCode.OK, edited.status, edited.bodyAsText())
        val stateful = propertyValues(fixture.appearance)
            .filter { it.string("propertyId") == fill && it.states().isNotEmpty() }
        assertEquals(1, stateful.size)
        assertEquals("#000", stateful.single().string("value"))
    }

    @Test
    fun `a name based write cannot update a legacy row with a foreign state`() = withService {
        val fixture = fixture()
        val fill = property("fill", "color")
        val child = query("SELECT id FROM components WHERE name = 'Child'")
        val shadow = query(
            "INSERT INTO states (component_id, name) VALUES ('${fixture.component}', 'disabled') RETURNING id",
        )
        val path = "/api/design-systems/${fixture.ds}/invariant-property-values"
        val created = post(
            path,
            """{"propertyId":"$fill","componentId":"${fixture.component}","appearanceId":"${fixture.appearance}",""" +
                """"value":"#fff","stateSetId":"${stateSet(shadow)}"}""",
        )
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        // Прежний клиент выбирал состояние по имени среди всех компонентов. Воспроизводим такую строку.
        execute("UPDATE states SET component_id = '$child' WHERE id = '$shadow'")

        val response = setValue(fixture.appearance, fill, emptyList(), value = "#000", states = listOf("disabled"))
        assertEquals(HttpStatusCode.UnprocessableEntity, response.status)
        assertEquals("state_not_in_component", code(response))
        val stored = propertyValues(fixture.appearance).single { it.string("propertyId") == fill }
        assertEquals("#fff", stored.string("value"))
        assertEquals(HttpStatusCode.OK, delete("$path/${id(created.bodyAsText())}").status)
    }

    private fun commonState(name: String) =
        query("SELECT id FROM states WHERE component_id IS NULL AND name = '$name'")

    private suspend fun stateSet(vararg stateIds: String): String {
        val ids = stateIds.joinToString(",") { "\"$it\"" }
        val response = post("/api/design-systems/catalog/state-sets/resolve", """{"stateIds":[$ids]}""")
        assertTrue(response.status.isSuccess(), response.bodyAsText())
        return id(response.bodyAsText())
    }

    /** Признак свойства так, как его записал бы импорт меты: общие состояния по именам. */
    private fun declareSupport(property: String, combinations: Boolean, vararg states: String) {
        execute("UPDATE properties SET state_combinations = $combinations WHERE id = '$property'")
        execute("DELETE FROM property_supported_states WHERE property_id = '$property'")
        states.forEach { name ->
            execute(
                "INSERT INTO property_supported_states (property_id, state_id) " +
                    "SELECT '$property', id FROM states WHERE component_id IS NULL AND name = '$name'",
            )
        }
        importFixtureCore(service.postgres)
    }

    private fun execute(sql: String) = DriverManager.getConnection(
        service.postgres.jdbcUrl,
        service.postgres.username,
        service.postgres.password,
    ).use { connection -> connection.createStatement().use { it.execute(sql) } }

    @Test
    fun `a token reference stores the token id with an empty value and follows a rename`() = withService {
        val fixture = fixture()
        val fill = property("fill", "color")
        val tokenBody = """{"name":"surface","type":"color"}"""
        val token = id(post("/api/design-systems/${fixture.ds}/tokens", tokenBody).bodyAsText())
        val styleA = styleOf(model(fixture.appearance), "size", "a")
        val set = setValue(fixture.appearance, fill, listOf(styleA), token = token)
        assertEquals(HttpStatusCode.OK, set.status, set.bodyAsText())
        val stored = "SELECT token_id || '|' || coalesce(value, '') FROM variation_property_value_revisions " +
            "ORDER BY version_sequence_number DESC LIMIT 1"
        assertEquals("$token|", query(stored))
        assertEquals(
            HttpStatusCode.OK,
            patch("/api/design-systems/${fixture.ds}/tokens/$token", """{"name":"surface-renamed"}""").status,
        )
        val value = valuesOf(fixture.appearance, fill, styleA).single()
        assertEquals(token, value.string("tokenId"))
        assertTrue(value.getValue("value") is JsonNull)
        assertEquals("token_not_found", code(setValue(fixture.appearance, fill, listOf(styleA), token = MISSING_ID)))
    }

    // ── вложенные компоненты ───────────────────────────────────────────────────────────────────────

    @Test
    fun `clearing a published nested style records its deletion in the journal`() = withService {
        val fixture = fixture()
        val child = importChild(fixture.ds)
        val nested = property("buttonStyle", "component_style")
        val style = styleOf(model(fixture.appearance), "size", "a")
        val childStyle = styleOf(model(child), "size", "x")
        for (styles in listOf(emptyList(), listOf(style))) {
            assertEquals(
                HttpStatusCode.OK,
                setValue(fixture.appearance, nested, styles, reference = reference(child, childStyle)).status,
            )
        }
        val stored = propertyValues(fixture.appearance).filter { it.string("propertyId") == nested }
        assertEquals(2, stored.size)
        publish(fixture.ds)

        for (value in stored) {
            val type = if (value.getValue("styleIds").jsonArray.isEmpty()) {
                "invariant-property-value"
            } else {
                "variation-property-value"
            }
            val path = if (type == "invariant-property-value") "invariant" else "variation"
            val removed = delete("/api/design-systems/${fixture.ds}/$path-property-values/${value.string("id")}")
            assertEquals(HttpStatusCode.OK, removed.status, removed.bodyAsText())
            val journal = changes(fixture.ds)
            assertTrue(
                journal.any {
                    it.string("entityType") == type && it.string("entityId") == value.string("id") &&
                        it.string("operation") == "deleted"
                },
                journal.toString(),
            )
        }
        val actions = get("/api/design-systems/${fixture.ds}/changes/actions?source=components")
        assertEquals(HttpStatusCode.OK, actions.status, actions.bodyAsText())
        val items = json.parseToJsonElement(actions.bodyAsText()).jsonObject.getValue("items").jsonArray
        assertEquals(2, items.size)
        assertTrue(items.all { it.jsonObject.string("operation") == "deleted" })
        assertEquals(
            "0",
            query(
                "SELECT count(*) FROM (SELECT DISTINCT ON (component_style_reference_id) deleted " +
                    "FROM component_style_reference_revisions " +
                    "ORDER BY component_style_reference_id, version_sequence_number DESC) latest WHERE NOT deleted",
            ),
        )
        val deletions = changes(fixture.ds).filter { change ->
            stored.any { it.string("id") == change.string("entityId") }
        }
        assertEquals(2, deletions.size)
        for (change in deletions) {
            val restored = revert(fixture.ds, change)
            assertEquals(HttpStatusCode.OK, restored.status, restored.bodyAsText())
        }
        val restored = propertyValues(fixture.appearance).filter { it.string("propertyId") == nested }
        assertEquals(2, restored.size)
        assertTrue(restored.all { it.getValue("reference").jsonObject.string("reference") == "child.x" })
    }

    @Test
    fun `clearing a new nested style leaves no orphan reference changes in the journal`() = withService {
        val fixture = fixture()
        val child = importChild(fixture.ds)
        val nested = property("buttonStyle", "component_style")
        val style = styleOf(model(fixture.appearance), "size", "a")
        val childStyle = styleOf(model(child), "size", "x")
        setValue(fixture.appearance, nested, listOf(style), reference = reference(child, childStyle))
        val value = valuesOf(fixture.appearance, nested, style).single()

        val removed = delete("/api/design-systems/${fixture.ds}/variation-property-values/${value.string("id")}")
        assertEquals(HttpStatusCode.OK, removed.status, removed.bodyAsText())

        val orphanChanges = changes(fixture.ds).filter {
            it.string("entityType").startsWith("component-style-reference") ||
                it.string("entityId") == value.string("id")
        }
        assertTrue(orphanChanges.isEmpty(), orphanChanges.toString())
    }

    @Test
    fun `raw component style writes require a resolved reference and partial updates preserve it`() = withService {
        val fixture = fixture()
        val child = importChild(fixture.ds)
        val nested = property("buttonStyle", "component_style")
        val styleA = styleOf(model(fixture.appearance), "size", "a")
        val childX = styleOf(model(child), "size", "x")
        val stateSet = query("SELECT id FROM state_sets WHERE cardinality(state_ids) = 0 LIMIT 1")
        val common = """"propertyId":"$nested","appearanceId":"${fixture.appearance}","stateSetId":"$stateSet","value":"junk""""
        for ((path, extra) in listOf(
            "invariant-property-values" to """"componentId":"${fixture.component}",""",
            "variation-property-values" to """"styleId":"$styleA",""",
            "style-combinations" to "",
        )) {
            val response = post("/api/design-systems/${fixture.ds}/$path", "{$extra$common}")
            assertEquals(HttpStatusCode.UnprocessableEntity, response.status, response.bodyAsText())
            assertTrue(response.bodyAsText().contains("reference_required"))
        }
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, nested, listOf(styleA), reference = reference(child, childX)).status,
        )
        val value = valuesOf(fixture.appearance, nested, styleA).single()
        val path = "/api/design-systems/${fixture.ds}/variation-property-values/${value.string("id")}"
        val partial = patch(path, """{"alpha":"0.5"}""")
        assertEquals(HttpStatusCode.OK, partial.status, partial.bodyAsText())
        val invalid = patch(path, """{"value":"junk"}""")
        assertEquals(HttpStatusCode.UnprocessableEntity, invalid.status, invalid.bodyAsText())
        val stored = valuesOf(fixture.appearance, nested, styleA).single()
        assertEquals("child.x", stored.string("value"))
        assertEquals("child.x", stored.getValue("reference").jsonObject.string("reference"))
        assertEquals("0.5", stored.string("alpha"))
    }

    @Test
    fun `a nested style reference is written validated rebuilt on rename and protects its target`() = withService {
        val fixture = fixture()
        val child = importChild(fixture.ds)
        val nested = property("buttonStyle", "component_style")
        val styleA = styleOf(model(fixture.appearance), "size", "a")
        val childX = styleOf(model(child), "size", "x")

        val set = setValue(fixture.appearance, nested, listOf(styleA), reference = reference(child, childX))
        assertEquals(HttpStatusCode.OK, set.status, set.bodyAsText())
        val written = valuesOf(fixture.appearance, nested, styleA).single()
        assertEquals("child.x", written.string("value"))
        assertEquals("child.x", written.getValue("reference").jsonObject.string("reference"))
        assertEquals("1", query("SELECT count(*) FROM component_style_references"))
        assertEquals("1", query("SELECT count(*) FROM component_deps WHERE type = 'reuse'"))

        val stateful = setValue(
            fixture.appearance,
            nested,
            listOf(styleA),
            states = listOf("pressed"),
            reference = reference(child, childX),
        )
        assertEquals(HttpStatusCode.OK, stateful.status, stateful.bodyAsText())
        assertEquals("2", query("SELECT count(*) FROM component_style_references"))

        val xValue = valueOf(model(child), "size", "x")
        val renamed =
            patch("/api/design-systems/${fixture.ds}/appearance-variation-values/$xValue", """{"displayName":"xl"}""")
        assertEquals(HttpStatusCode.OK, renamed.status, renamed.bodyAsText())
        val texts = valuesOf(fixture.appearance, nested, styleA)
            .map { it.getValue("reference").jsonObject.string("reference") }
        assertEquals(setOf("child.xl"), texts.toSet())
        // Экспорт читает текст ссылки из самого значения-владельца.
        assertEquals(setOf("child.xl"), valuesOf(fixture.appearance, nested, styleA).map { it.string("value") }.toSet())

        val childSize = axisOf(model(child), "size")
        assertEquals("reference_in_use", code(delete("/api/design-systems/${fixture.ds}/appearances/$child")))
        assertEquals(
            "reference_in_use",
            code(delete("/api/design-systems/${fixture.ds}/appearances/$child/axes/$childSize")),
        )
        val cascaded =
            delete("/api/design-systems/${fixture.ds}/appearances/$child/axes/$childSize?confirmCascade=true")
        assertEquals(HttpStatusCode.OK, cascaded.status, cascaded.bodyAsText())
        assertTrue(valuesOf(fixture.appearance, nested, styleA).isEmpty())
    }

    @Test
    fun `a nested reference rejects a missing target foreign styles cycles and chains over the limit`() = withService {
        val fixture = fixture()
        val child = importChild(fixture.ds)
        val nested = property("buttonStyle", "component_style")
        val childNested = property("childStyle", "component_style", component = "Child")
        val styleA = styleOf(model(fixture.appearance), "size", "a")
        val childX = styleOf(model(child), "size", "x")
        suspend fun set(target: String, vararg styles: String) =
            setValue(fixture.appearance, nested, listOf(styleA), reference = reference(target, *styles))

        assertEquals("reference_target_not_found", code(set(MISSING_ID)))
        assertEquals("reference_invalid_styles", code(set(child, styleA)))
        val padding = property("padding", "dimension")
        val misplaced = setValue(
            fixture.appearance,
            padding,
            listOf(styleA),
            value = "1",
            reference = reference(child, childX),
        )
        assertEquals("reference_not_allowed", code(misplaced))
        assertEquals("reference_cycle", code(set(fixture.appearance)))

        assertEquals(HttpStatusCode.OK, set(child, childX).status)
        val back = setValue(child, childNested, listOf(childX), reference = reference(fixture.appearance, styleA))
        assertEquals("reference_cycle", code(back))
    }

    @Test
    fun `Core nesting stays immutable while DS style selection changes and hidden targets block active references`() = withService {
        val fixture = fixture()
        val child = importChild(fixture.ds)
        val nested = property("buttonStyle", "component_style")
        val styleA = styleOf(model(fixture.appearance), "size", "a")
        val childX = styleOf(model(child), "size", "x")
        val childY = styleOf(model(child), "size", "y")
        suspend fun importCore(version: String, target: String) {
            val components = """[{"name":"Button","properties":[{"name":"buttonStyle","type":"component_style","platformNames":["buttonStyle"],"componentTargets":["$target"]}],"dependencies":[{"component":"Child"}]},{"name":"Child","properties":[]}]"""
            val response = post("/api/admin/component-config/import-api-meta", coreReleasePayload(version, components))
            assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
            val release = query("SELECT id FROM core_releases WHERE version = '$version'")
            val draft =
                query(
                    "SELECT id FROM design_system_versions WHERE design_system_id = '${fixture.ds}' AND status = 'draft'",
                )
            val revision = query("SELECT core_selection_revision FROM design_system_versions WHERE id = '$draft'")
            val selected = put(
                "/api/design-systems/${fixture.ds}/core-settings/compose",
                """{"channel":"stable","releaseId":"$release","expectedDraftId":"$draft","expectedCoreSelectionRevision":$revision}""",
            )
            assertEquals(HttpStatusCode.OK, selected.status, selected.bodyAsText())
        }
        suspend fun compatibility(version: String = ""): JsonObject {
            val response = get("/api/design-systems/${fixture.ds}/compatibility$version")
            assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
            return json.parseToJsonElement(response.bodyAsText()).jsonObject
        }
        importCore("A", "Child")
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, nested, listOf(styleA), reference = reference(child, childX)).status,
        )
        publish(fixture.ds)
        val published =
            query(
                "SELECT id FROM design_system_versions WHERE design_system_id = '${fixture.ds}' AND status = 'published'",
            )
        val before = query("SELECT normalized_meta FROM core_releases WHERE version = 'A'")
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, nested, listOf(styleA), reference = reference(child, childY)).status,
        )
        assertEquals(before, query("SELECT normalized_meta FROM core_releases WHERE version = 'A'"))
        assertEquals("child.y", valuesOf(fixture.appearance, nested, styleA).single().string("value"))
        val historical =
            get("/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/editor-model?versionId=$published")
        assertTrue(historical.bodyAsText().contains("child.x"), historical.bodyAsText())
        assertEquals("0", compatibility().string("blockingCount"))
        val childComponent = query("SELECT id FROM components WHERE name = 'Child'")
        val childLink =
            query(
                "SELECT id FROM design_system_components WHERE design_system_id = '${fixture.ds}' AND component_id = '$childComponent'",
            )
        assertEquals(
            HttpStatusCode.OK,
            delete("/api/design-systems/${fixture.ds}/design-system-components/$childLink").status,
        )
        assertEquals(
            "CORE_COMPONENT_REFERENCE_UNAVAILABLE",
            compatibility().getValue("items").jsonArray.single().jsonObject.string("code"),
        )
        val restored =
            post("/api/design-systems/${fixture.ds}/design-system-components", """{"componentId":"$childComponent"}""")
        assertEquals(HttpStatusCode.Created, restored.status, restored.bodyAsText())
        assertEquals("0", compatibility().string("blockingCount"))
        importCore("B", "Button")
        assertEquals(
            "CORE_COMPONENT_TARGET_CONFLICT",
            compatibility().getValue("items").jsonArray.single().jsonObject.string("code"),
        )
        assertEquals("0", compatibility("?versionId=$published").string("blockingCount"))
        val rejected = setValue(fixture.appearance, nested, listOf(styleA), reference = reference(child, childX))
        assertEquals(HttpStatusCode.UnprocessableEntity, rejected.status, rejected.bodyAsText())
        assertEquals("child.y", valuesOf(fixture.appearance, nested, styleA).single().string("value"))
        assertEquals(before, query("SELECT normalized_meta FROM core_releases WHERE version = 'A'"))
        assertEquals(
            HttpStatusCode.OK,
            post("/api/admin/component-config/import-api-meta", coreReleasePayload("C", "[]")).status,
        )
        assertEquals(
            HttpStatusCode.OK,
            delete("/api/design-systems/${fixture.ds}/design-system-components/$childLink").status,
        )
        val restoredRemoved =
            post("/api/design-systems/${fixture.ds}/design-system-components", """{"componentId":"$childComponent"}""")
        assertEquals(HttpStatusCode.Created, restoredRemoved.status, restoredRemoved.bodyAsText())
        assertEquals(childLink, id(restoredRemoved.bodyAsText()))
        assertEquals("0", compatibility("?versionId=$published").string("blockingCount"))
    }

    // ── конфигурации ───────────────────────────────────────────────────────────────────────────────

    @Test
    fun `a new configuration gets a color scheme axis and the default one cannot be removed`() = withService {
        val fixture = fixture()
        val newBody = """{"componentId":"${fixture.component}"}"""
        val created = post("/api/design-systems/${fixture.ds}/appearances/new", newBody)
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val appearance = json.parseToJsonElement(created.bodyAsText()).jsonObject
        assertEquals("new", appearance.string("name"))
        assertEquals("false", appearance.getValue("isDefault").jsonPrimitive.content)
        val model = model(appearance.string("id"))
        assertEquals(listOf("view"), axisNames(model))
        val axis = model.getValue("axes").jsonArray.single().jsonObject
        assertEquals("true", axis.getValue("locked").jsonPrimitive.content)
        assertEquals(emptyList(), model.getValue("propertyValues").jsonArray.toList())
        val named = """{"componentId":"${fixture.component}","name":"new"}"""
        assertEquals("appearance_name_taken", code(post("/api/design-systems/${fixture.ds}/appearances/new", named)))

        assertEquals(
            "default_appearance_protected",
            code(delete("/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}")),
        )
        val renamed =
            patch("/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}", """{"name":"main"}""")
        assertEquals(HttpStatusCode.OK, renamed.status)
        assertEquals(
            HttpStatusCode.OK,
            delete("/api/design-systems/${fixture.ds}/appearances/${appearance.string("id")}").status,
        )
    }

    @Test
    fun `configuration names are kebab-case on every write path`() = withService {
        val fixture = fixture()
        val newBody = """{"componentId":"${fixture.component}"}"""
        val first = json.parseToJsonElement(
            post("/api/design-systems/${fixture.ds}/appearances/new", newBody).bodyAsText(),
        ).jsonObject
        val second = json.parseToJsonElement(
            post("/api/design-systems/${fixture.ds}/appearances/new", newBody).bodyAsText(),
        ).jsonObject
        assertEquals("new", first.string("name"))
        assertEquals("new-2", second.string("name"))

        val copy = post("/api/design-systems/${fixture.ds}/appearances/${first.string("id")}/duplicate", "{}")
        assertEquals(HttpStatusCode.Created, copy.status, copy.bodyAsText())
        assertEquals("new-copy", json.parseToJsonElement(copy.bodyAsText()).jsonObject.string("name"))

        val spaced =
            patch("/api/design-systems/${fixture.ds}/appearances/${first.string("id")}", """{"name":"Accordion new"}""")
        assertEquals(HttpStatusCode.UnprocessableEntity, spaced.status)
        assertEquals("appearance_name_invalid", code(spaced))
        val raw = """{"componentId":"${fixture.component}","name":"Main view"}"""
        assertEquals("appearance_name_invalid", code(post("/api/design-systems/${fixture.ds}/appearances", raw)))
        val named = """{"componentId":"${fixture.component}","name":"Dense"}"""
        assertEquals("appearance_name_invalid", code(post("/api/design-systems/${fixture.ds}/appearances/new", named)))
        assertEquals(
            HttpStatusCode.OK,
            patch(
                "/api/design-systems/${fixture.ds}/appearances/${first.string("id")}",
                """{"name":"dense-mode"}""",
            ).status,
        )

        val imported = importConfig(fixture.ds, "Spaced name", config("view", "size"))
        assertEquals(HttpStatusCode.OK, imported.status, imported.bodyAsText())
        assertTrue(imported.bodyAsText().contains("appearance_name_invalid"), imported.bodyAsText())
        assertEquals("0", query("SELECT count(*) FROM (${latestAppearances()}) a WHERE name = 'Spaced name'"))
    }

    @Test
    fun `configuration names may not give the same identifier in code`() = withService {
        val fixture = fixture()
        val newBody = """{"componentId":"${fixture.component}"}"""
        suspend fun created() = json.parseToJsonElement(
            post("/api/design-systems/${fixture.ds}/appearances/new", newBody).bodyAsText(),
        ).jsonObject
        val first = created()
        val second = created()
        assertEquals("new-2", second.string("name"))

        // `new-2` и `new2` дают один идентификатор `new2` и один файл конфига.
        val renamed =
            patch("/api/design-systems/${fixture.ds}/appearances/${first.string("id")}", """{"name":"new2"}""")
        assertEquals(HttpStatusCode.Conflict, renamed.status, renamed.bodyAsText())
        assertEquals("APPEARANCE_NAME_CONFLICT", code(renamed))
        val duplicated =
            post(
                "/api/design-systems/${fixture.ds}/appearances/${first.string("id")}/duplicate",
                """{"name":"New-2"}""",
            )
        assertEquals("appearance_name_invalid", code(duplicated))
        val sameKey =
            post(
                "/api/design-systems/${fixture.ds}/appearances/${first.string("id")}/duplicate",
                """{"name":"ne-w2"}""",
            )
        assertEquals(HttpStatusCode.UnprocessableEntity, sameKey.status, sameKey.bodyAsText())
        assertEquals("appearance_name_taken", code(sameKey))

        // Сгенерированное имя обходит занятый ключ: после `new3` следующая новая конфигурация — `new-4`.
        assertEquals(
            HttpStatusCode.OK,
            patch("/api/design-systems/${fixture.ds}/appearances/${first.string("id")}", """{"name":"new3"}""").status,
        )
        assertEquals("new", created().string("name"))
        assertEquals("new-4", created().string("name"))

        val imported = importConfig(fixture.ds, "new-3", config("view", "size"))
        assertEquals(HttpStatusCode.OK, imported.status, imported.bodyAsText())
        assertTrue(imported.bodyAsText().contains("appearance_name_taken"), imported.bodyAsText())
    }

    @Test
    fun `a duplicate is independent keeps states and references and repeats with the same key`() = withService {
        val fixture = fixture()
        val child = importChild(fixture.ds)
        val padding = property("padding", "dimension")
        val nested = property("buttonStyle", "component_style")
        val styleA = styleOf(model(fixture.appearance), "size", "a")
        val childX = styleOf(model(child), "size", "x")
        setValue(fixture.appearance, padding, listOf(styleA), value = "2")
        setValue(fixture.appearance, padding, listOf(styleA), value = "5", states = listOf("pressed"))
        setValue(fixture.appearance, nested, listOf(styleA), reference = reference(child, childX))

        val path = "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/duplicate"
        val first = post(path, """{"name":"copy"}""", key = "dup-1")
        val replay = post(path, """{"name":"copy"}""", key = "dup-1")
        assertEquals(HttpStatusCode.Created, first.status, first.bodyAsText())
        assertEquals(first.bodyAsText(), replay.bodyAsText())
        val copy = json.parseToJsonElement(first.bodyAsText()).jsonObject.string("id")
        assertEquals("1", query("SELECT count(*) FROM (${latestAppearances()}) a WHERE name = 'copy'"))
        assertEquals(listOf("view", "size"), axisNames(model(copy)))
        val copiedA = styleOf(model(copy), "size", "a")
        val copiedStates = valuesOf(copy, padding, copiedA).map { it.states() }.toSet()
        assertEquals(setOf(listOf<String>(), listOf("pressed")), copiedStates)
        val copiedReference = valuesOf(copy, nested, copiedA).single().getValue("reference").jsonObject
        assertEquals("child.x", copiedReference.string("reference"))

        setValue(copy, padding, listOf(copiedA), value = "9")
        val original = valuesOf(fixture.appearance, padding, styleA).first { it.states().isEmpty() }
        assertEquals("2", original.string("value"))
    }

    @Test
    fun `parallel edits of different entities merge and the same field is reported as overwritten`() = withService {
        val fixture = fixture()
        val model = model(fixture.appearance)
        val size = axisOf(model, "size")
        val value = valueOf(model, "size", "a")
        val base = query("SELECT revision::text FROM entity_edit_states WHERE entity_id = '$size'").toLong()

        val first =
            patch(
                "/api/design-systems/${fixture.ds}/appearance-variations/$size",
                """{"displayName":"scale"}""",
                base = base,
            )
        assertEquals(HttpStatusCode.OK, first.status, first.bodyAsText())
        assertTrue(first.headers["X-DS-Mutation-Metadata"].orEmpty().contains("\"warnings\": []"))
        val other =
            patch(
                "/api/design-systems/${fixture.ds}/appearance-variation-values/$value",
                """{"displayName":"alpha"}""",
                base = 0,
            )
        assertEquals(HttpStatusCode.OK, other.status, other.bodyAsText())
        val stale =
            patch(
                "/api/design-systems/${fixture.ds}/appearance-variations/$size",
                """{"displayName":"measure"}""",
                base = base,
            )
        assertEquals(HttpStatusCode.OK, stale.status, stale.bodyAsText())
        assertTrue(stale.headers["X-DS-Mutation-Metadata"].orEmpty().contains("/display_name"))
        assertEquals(listOf("view", "measure"), axisNames(model(fixture.appearance)))
    }

    // ── журнал и откат ─────────────────────────────────────────────────────────────────────────────

    @Test
    fun `a rename is journaled and its revert restores the previous name`() = withService {
        val fixture = fixture()
        publish(fixture.ds)
        val size = axisOf(model(fixture.appearance), "size")
        val renamed =
            patch("/api/design-systems/${fixture.ds}/appearance-variations/$size", """{"displayName":"scale"}""")
        assertEquals(HttpStatusCode.OK, renamed.status)

        val change = changes(fixture.ds).single {
            it.string("entityType") == "appearance-variation" && it.string("entityId") == size &&
                it.getValue("changedPaths").jsonArray.any { path -> path.jsonPrimitive.content == "/display_name" }
        }
        assertEquals("updated", change.string("operation"))
        val reverted = revert(fixture.ds, change)
        assertEquals(HttpStatusCode.OK, reverted.status, reverted.bodyAsText())
        assertEquals(listOf("view", "size"), axisNames(model(fixture.appearance)))
    }

    @Test
    fun `reverting the creation of an axis that already carries values is refused without a cascade`() = withService {
        val fixture = fixture()
        val added =
            post(
                "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/axes",
                """{"name":"shape","values":["square"]}""",
            )
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())
        val axis = json.parseToJsonElement(added.bodyAsText()).jsonObject.string("id")
        val padding = property("padding", "dimension")
        val square = styleOf(model(fixture.appearance), "shape", "square")
        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, padding, listOf(square), value = "4").status)

        val creation = changes(fixture.ds).single {
            it.string("entityType") == "appearance-variation" && it.string("entityId") == axis
        }
        val reverted = revert(fixture.ds, creation)
        assertEquals(HttpStatusCode.Conflict, reverted.status, reverted.bodyAsText())
        assertEquals("REVERT_DEPENDENCY_CONFLICT", code(reverted))
        assertEquals(listOf("shape", "size", "view"), axisNames(model(fixture.appearance)).sorted())
    }

    @Test
    fun `selection revert of an axis creation shows and reverts the values that depend on it`() = withService {
        val fixture = fixture()
        val added =
            post(
                "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/axes",
                """{"name":"shape","values":["square"]}""",
            )
        assertEquals(HttpStatusCode.Created, added.status, added.bodyAsText())
        val padding = property("padding", "dimension")
        val square = styleOf(model(fixture.appearance), "shape", "square")
        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, padding, listOf(square), value = "4").status)
        val actions = json.parseToJsonElement(get("/api/design-systems/${fixture.ds}/changes/actions").bodyAsText())
            .jsonObject.getValue("items").jsonArray.map { it.jsonObject }
        val creation = actions.first { it.string("entityType") == "appearance-variation" }.string("actionId")
        val draft = json.parseToJsonElement(get("/api/design-systems/${fixture.ds}").bodyAsText()).jsonObject
        fun body(fingerprint: String? = null) = JsonObject(
            mapOf(
                "draftId" to draft.getValue("draftId"),
                "draftRevision" to draft.getValue("draftRevision"),
                "selection" to JsonObject(
                    mapOf("mode" to JsonPrimitive("ids"), "actionIds" to JsonArray(listOf(JsonPrimitive(creation)))),
                ),
            ) + listOfNotNull(fingerprint?.let { "fingerprint" to JsonPrimitive(it) }),
        ).toString()

        val previewed = post("/api/design-systems/${fixture.ds}/changes/revert-selection/preview", body())
        assertEquals(HttpStatusCode.OK, previewed.status, previewed.bodyAsText())
        val plan = json.parseToJsonElement(previewed.bodyAsText()).jsonObject
        assertEquals(JsonNull, plan.getValue("blockedReason"), plan.toString())
        assertTrue(plan.getValue("related").jsonArray.isNotEmpty(), plan.toString())
        assertEquals(listOf("shape", "size", "view"), axisNames(model(fixture.appearance)).sorted())

        val reverted = post(
            "/api/design-systems/${fixture.ds}/changes/revert-selection",
            body(plan.string("fingerprint")),
            "selection-axis",
        )
        assertEquals(HttpStatusCode.OK, reverted.status, reverted.bodyAsText())
        assertEquals(listOf("size", "view"), axisNames(model(fixture.appearance)).sorted())
    }

    // ── импорт и права ─────────────────────────────────────────────────────────────────────────────

    @Test
    fun `an import keeps display names of axes and values`() = withService {
        val fixture = fixture()
        val size = axisOf(model(fixture.appearance), "size")
        patch("/api/design-systems/${fixture.ds}/appearance-variations/$size", """{"displayName":"scale"}""")
        val value = valueOf(model(fixture.appearance), "scale", "a")
        patch("/api/design-systems/${fixture.ds}/appearance-variation-values/$value", """{"displayName":"alpha"}""")

        val again = importConfig(fixture.ds, "default", config("view", "scale", values = listOf("alpha", "b")))
        assertEquals(HttpStatusCode.OK, again.status, again.bodyAsText())
        val model = model(fixture.appearance)
        assertEquals(listOf("view", "scale"), axisNames(model))
        assertEquals(listOf("alpha", "b"), valueNames(model, "scale"))
        assertEquals("true", model.getValue("appearance").jsonObject.getValue("isDefault").jsonPrimitive.content)
        val scale = axisOf(model, "scale")
        assertEquals(
            "size",
            query(
                "SELECT name FROM $RESOLVED_VARIATIONS_TEST_SQL variations WHERE id = " +
                    "(SELECT variation_id FROM appearance_variations WHERE id = '$scale')",
            ),
        )
    }

    @Test
    fun `a viewer cannot change the model and a foreign design system is not found`() = withService {
        val fixture = fixture()
        val denied = service.builder.client.post(
            "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/axes",
        ) {
            actor(admin = false, role = "viewer")
            contentType(ContentType.Application.Json)
            setBody("""{"name":"shape"}""")
        }
        // Дизайн-система фикстуры глобальная для проекта-читателя: запись недоступна, оформление не раскрывается.
        assertTrue(denied.status == HttpStatusCode.Forbidden || denied.status == HttpStatusCode.NotFound)
        assertEquals("1", query("SELECT count(*) FROM $RESOLVED_VARIATIONS_TEST_SQL variations WHERE name = 'size'"))
        val unknown = get("/api/design-systems/${fixture.ds}/appearances/$MISSING_ID/editor-model")
        assertEquals(HttpStatusCode.NotFound, unknown.status)
    }

    @Test
    fun `axis creation repeats the saved result and a legacy delete leaves own values to the client`() = withService {
        val fixture = fixture()
        val path = "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/axes"
        val first = post(path, """{"name":"shape","values":["square"]}""", key = "axis-1")
        val replay = post(path, """{"name":"shape","values":["square"]}""", key = "axis-1")
        assertEquals(HttpStatusCode.Created, first.status, first.bodyAsText())
        assertEquals(first.bodyAsText(), replay.bodyAsText())
        assertEquals(listOf("view", "size", "shape"), axisNames(model(fixture.appearance)))

        val padding = property("padding", "dimension")
        val square = styleOf(model(fixture.appearance), "shape", "square")
        setValue(fixture.appearance, padding, listOf(square), value = "4")
        val squareValue = valueOf(model(fixture.appearance), "shape", "square")
        val removed = delete("/api/design-systems/${fixture.ds}/appearance-variation-values/$squareValue")
        assertEquals(HttpStatusCode.OK, removed.status, removed.bodyAsText())
        assertTrue(valueNames(model(fixture.appearance), "shape").isEmpty())
    }

    @Test
    fun `removals and reorders repeat the saved result for the same key`() = withService {
        val fixture = fixture()
        post(
            "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/axes",
            """{"name":"shape","values":["square"]}""",
        )
        val shape = axisOf(model(fixture.appearance), "shape")
        val path = "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/axes/$shape"
        val first = delete(path, key = "remove-1")
        val replay = delete(path, key = "remove-1")
        assertEquals(HttpStatusCode.OK, first.status, first.bodyAsText())
        assertEquals(HttpStatusCode.OK, replay.status, replay.bodyAsText())
        assertEquals(first.bodyAsText(), replay.bodyAsText())
        assertEquals(HttpStatusCode.NotFound, delete(path, key = "remove-2").status)
    }

    @Test
    fun `export and reimport preserve combination states without a base value`() = withService {
        val fixture = fixture()
        val padding = property("padding", "dimension")
        val model = model(fixture.appearance)
        val styles = listOf(styleOf(model, "size", "a"), styleOf(model, "view", "default"))
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, padding, styles, value = "55", states = listOf("pressed")).status,
        )
        val response = post("/api/design-systems/${fixture.ds}/component-config/export", """{"platform":"compose"}""")
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val config = json.parseToJsonElement(response.bodyAsText()).jsonObject.getValue("components").jsonArray
            .map { it.jsonObject }.single { it.string("styleName") == "default" }.getValue("config").jsonObject
        val value = config.getValue("variations").jsonArray.flatMap { axis ->
            axis.jsonObject.getValue("values").jsonArray.map { it.jsonObject }
        }.single { it["targets"]?.jsonArray?.isNotEmpty() == true }
            .getValue("properties").jsonObject.getValue("padding").jsonObject
        assertTrue(value["default"] == null || value["default"] == JsonNull)
        assertTrue(value["value"] == null || value["value"] == JsonNull)
        val state = value.getValue("states").jsonArray.single().jsonObject
        assertEquals("55", state.getValue("value").jsonPrimitive.content)
        assertEquals(listOf("pressed"), state.getValue("state").jsonArray.map { it.jsonPrimitive.content })
        val before = propertyValues(fixture.appearance)
        repeat(2) {
            val imported = importConfig(fixture.ds, "default", config.toString())
            assertEquals(HttpStatusCode.OK, imported.status, imported.bodyAsText())
            val report = json.parseToJsonElement(imported.bodyAsText()).jsonObject
            assertEquals("0", report.string("updated"), imported.bodyAsText())
            assertEquals("1", report.string("unchanged"), imported.bodyAsText())
            assertEquals(before, propertyValues(fixture.appearance))
            val exportedAgain =
                post("/api/design-systems/${fixture.ds}/component-config/export", """{"platform":"compose"}""")
            assertEquals(HttpStatusCode.OK, exportedAgain.status, exportedAgain.bodyAsText())
            assertEquals(
                json.parseToJsonElement(response.bodyAsText()),
                json.parseToJsonElement(exportedAgain.bodyAsText()),
            )
        }
    }

    @Test
    fun `null combination base with alpha or adjustment survives export and reimport`() = withService {
        val fixture = fixture()
        val fill = property("fill", "color")
        for (metadata in listOf(
            "\"alpha\":0.5",
            "\"alpha\":0",
            "\"adjustment\":5",
            "\"adjustment\":0",
            "\"alpha\":0.5,\"adjustment\":0",
        )) {
            val config = """{"colorSchemeVariationId":"view","variations":[
                {"id":"view","name":"view","values":[{"name":"default","properties":{}}]},
                {"id":"size","name":"size","values":[{"name":"a","targets":[{"properties":[{"id":"view","value":"default"}]}],
                "properties":{"fill":{"type":"color","value":null,$metadata,"states":[{"state":["pressed"],"value":"#123456"}]}}}]}]}"""
            val imported = importConfig(fixture.ds, "default", config)
            assertEquals(HttpStatusCode.OK, imported.status, imported.bodyAsText())
            val before = propertyValues(fixture.appearance).filter { it.string("propertyId") == fill }
            assertEquals(2, before.size, metadata)
            val base = before.single { it.states().isEmpty() }
            val expected = json.parseToJsonElement("{$metadata}").jsonObject
            for ((name, value) in expected) assertEquals(value.jsonPrimitive.content, base.string(name))
            val exported =
                post("/api/design-systems/${fixture.ds}/component-config/export", """{"platform":"compose"}""")
            assertEquals(HttpStatusCode.OK, exported.status, exported.bodyAsText())
            val exportedConfig = json.parseToJsonElement(
                exported.bodyAsText(),
            ).jsonObject.getValue("components").jsonArray
                .single().jsonObject.getValue("config").jsonObject
            repeat(2) {
                val repeated = importConfig(fixture.ds, "default", exportedConfig.toString())
                assertEquals(HttpStatusCode.OK, repeated.status, repeated.bodyAsText())
                val report = json.parseToJsonElement(repeated.bodyAsText()).jsonObject
                assertEquals("0", report.string("updated"), repeated.bodyAsText())
                assertEquals("1", report.string("unchanged"), repeated.bodyAsText())
                assertEquals(before, propertyValues(fixture.appearance).filter { it.string("propertyId") == fill })
                val again =
                    post("/api/design-systems/${fixture.ds}/component-config/export", """{"platform":"compose"}""")
                assertEquals(
                    json.parseToJsonElement(exported.bodyAsText()),
                    json.parseToJsonElement(again.bodyAsText()),
                )
            }
        }
    }

    @Test
    fun `a nested style state of a combination is updated and removed independently`() = withService {
        val fixture = fixture()
        val child = importChild(fixture.ds)
        val nested = property("buttonStyle", "component_style")
        val editor = model(fixture.appearance)
        val styles = listOf(styleOf(editor, "size", "a"), styleOf(editor, "view", "default"))
        val childModel = model(child)
        val childX = styleOf(childModel, "size", "x")
        val childY = styleOf(childModel, "size", "y")
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, nested, styles, reference = reference(child, childX)).status,
        )
        for (target in listOf(childX, childY)) {
            val response =
                setValue(
                    fixture.appearance,
                    nested,
                    styles,
                    states = listOf("pressed"),
                    reference = reference(child, target),
                )
            assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        }
        val stored = propertyValues(fixture.appearance).filter { it.string("propertyId") == nested }
        assertEquals(2, stored.size)
        assertEquals(setOf("child.x", "child.y"), stored.map { it.string("value") }.toSet())
        assertTrue(stored.all { it["reference"] is JsonObject })
        val scope = "propertyId=$nested&styleIds=${styles.joinToString(",")}&states=pressed"
        assertEquals(
            HttpStatusCode.OK,
            delete("/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/property-values?$scope").status,
        )
        assertEquals(
            "child.x",
            propertyValues(fixture.appearance).single { it.string("propertyId") == nested }.string("value"),
        )
    }

    @Test
    fun `a combination is found by its styles and written in the key order of the import`() = withService {
        val fixture = fixture()
        val values = """["a","b","c","d","e","f"]"""
        post(
            "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/axes",
            """{"name":"shape","values":$values}""",
        )
        post(
            "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/axes",
            """{"name":"tone","values":$values}""",
        )
        val padding = property("padding", "dimension")
        val model = model(fixture.appearance)
        val shapes = valueNames(model, "shape").map { styleOf(model, "shape", it) }
        val tones = valueNames(model, "tone").map { styleOf(model, "tone", it) }
        val pair = shapes.flatMap { left -> tones.map { right -> left to right } }.first { (left, right) ->
            (left < right) != (UUID.fromString(left) < UUID.fromString(right))
        }.toList()
        val key = pair.map(UUID::fromString).sorted().joinToString(",")
        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, padding, pair, value = "1").status)
        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, padding, pair, value = "2").status)
        assertEquals(
            "1",
            query("SELECT count(*) FROM style_combination_revisions WHERE combination_key = '$key' AND NOT deleted"),
        )
        val stored = propertyValues(fixture.appearance).filter { value ->
            value.string("propertyId") == padding &&
                value.getValue("styleIds").jsonArray.map { it.jsonPrimitive.content }.toSet() == pair.toSet()
        }
        assertEquals("2", stored.single().string("value"))
        val scope = "propertyId=$padding&styleIds=${pair.joinToString(",")}"
        val removed =
            delete("/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/property-values?$scope")
        assertEquals(HttpStatusCode.OK, removed.status, removed.bodyAsText())
    }

    @Test
    fun `a published version is read as it was and token names follow renames`() = withService {
        val fixture = fixture()
        val fill = property("fill", "color")
        val tokenBody = """{"name":"surface","type":"color"}"""
        val token = id(post("/api/design-systems/${fixture.ds}/tokens", tokenBody).bodyAsText())
        val styleA = styleOf(model(fixture.appearance), "size", "a")
        setValue(fixture.appearance, fill, listOf(styleA), token = token)
        publish(fixture.ds)
        val version = query(
            "SELECT id::text FROM design_system_versions " +
                "WHERE design_system_id = '${fixture.ds}' AND status = 'published'",
        )

        val size = axisOf(model(fixture.appearance), "size")
        patch("/api/design-systems/${fixture.ds}/appearance-variations/$size", """{"displayName":"scale"}""")
        patch("/api/design-systems/${fixture.ds}/tokens/$token", """{"name":"surface-renamed"}""")

        val current = model(fixture.appearance)
        assertEquals(listOf("view", "scale"), axisNames(current))
        assertEquals("surface-renamed", valuesOf(fixture.appearance, fill, styleA).single().string("tokenName"))
        val old =
            get("/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/editor-model?versionId=$version")
        assertEquals(HttpStatusCode.OK, old.status, old.bodyAsText())
        val oldModel = json.parseToJsonElement(old.bodyAsText()).jsonObject
        assertEquals(listOf("view", "size"), axisNames(oldModel))
    }

    @Test
    fun `reordering the axes of a target rebuilds the text of references to it`() = withService {
        val fixture = fixture()
        val child = importChild(fixture.ds)
        val nested = property("buttonStyle", "component_style")
        val styleA = styleOf(model(fixture.appearance), "size", "a")
        val childX = styleOf(model(child), "size", "x")
        val childDefault = styleOf(model(child), "view", "default")
        setValue(fixture.appearance, nested, listOf(styleA), reference = reference(child, childX, childDefault))
        assertEquals("child.default.x", valuesOf(fixture.appearance, nested, styleA).single().string("value"))

        val ids = listOf("size", "view").map { axisOf(model(child), it) }
        val orderPath = "/api/design-systems/${fixture.ds}/appearances/$child/axis-order"
        val moved = post(orderPath, """{"axisIds":[${ids.joinToString(",") { "\"$it\"" }}]}""")
        assertEquals(HttpStatusCode.OK, moved.status, moved.bodyAsText())
        val text = valuesOf(fixture.appearance, nested, styleA).single().getValue("reference").jsonObject
        assertEquals("child.x.default", text.string("reference"))
    }

    @Test
    fun `an import writes references of valued states`() = withService {
        val fixture = fixture()
        importChild(fixture.ds)
        val nested = property("buttonStyle", "component_style")
        val body = """{"colorSchemeVariationId":"view","invariants":{},"variations":[
            {"id":"view","name":"view","values":[{"name":"default","properties":{}}]},
            {"id":"size","name":"size","values":[
              {"name":"a","properties":{"buttonStyle":{"type":"component_style","value":"child.x",
                "states":[{"state":["pressed"],"type":"component_style","value":"child.y"}]}}},
              {"name":"b","properties":{}}]}]}"""
        val imported = importConfig(fixture.ds, "default", body)
        assertEquals(HttpStatusCode.OK, imported.status, imported.bodyAsText())
        val styleA = styleOf(model(fixture.appearance), "size", "a")
        val references = valuesOf(fixture.appearance, nested, styleA)
            .associate { it.states() to it.getValue("reference") }
        assertEquals(setOf(listOf<String>(), listOf("pressed")), references.keys)
        assertTrue(references.values.all { it !is JsonNull })
    }

    @Test
    fun `an import resolves references by the display names of the target`() = withService {
        val fixture = fixture()
        val child = importChild(fixture.ds)
        val nested = property("buttonStyle", "component_style")
        val xValue = valueOf(model(child), "size", "x")
        patch("/api/design-systems/${fixture.ds}/appearance-variation-values/$xValue", """{"displayName":"xl"}""")
        val body = """{"colorSchemeVariationId":"view","invariants":{},"variations":[
            {"id":"view","name":"view","values":[{"name":"default","properties":{}}]},
            {"id":"size","name":"size","values":[
              {"name":"a","properties":{"buttonStyle":{"type":"component_style","value":"child.xl"}}},
              {"name":"b","properties":{}}]}]}"""
        val imported = importConfig(fixture.ds, "default", body)
        assertEquals(HttpStatusCode.OK, imported.status, imported.bodyAsText())
        val styleA = styleOf(model(fixture.appearance), "size", "a")
        val stored = valuesOf(fixture.appearance, nested, styleA).single()
        assertEquals("child.xl", stored.getValue("reference").jsonObject.string("reference"))
    }

    @Test
    fun `an import with names that point to different axes after a swap is rejected`() = withService {
        val fixture = fixture()
        post(
            "/api/design-systems/${fixture.ds}/appearances/${fixture.appearance}/axes",
            """{"name":"kind","values":["p"]}""",
        )
        val kind = axisOf(model(fixture.appearance), "kind")
        val size = axisOf(model(fixture.appearance), "size")
        patch("/api/design-systems/${fixture.ds}/appearance-variations/$kind", """{"displayName":"tmp"}""")
        patch("/api/design-systems/${fixture.ds}/appearance-variations/$size", """{"displayName":"kind"}""")
        patch("/api/design-systems/${fixture.ds}/appearance-variations/$kind", """{"displayName":"size"}""")
        val before = axisNames(model(fixture.appearance))

        val body = """{"colorSchemeVariationId":"view","invariants":{},"variations":[
            {"id":"view","name":"view","values":[{"name":"default","properties":{}}]},
            {"id":"kind","name":"kind","values":[{"name":"p","properties":{}}]},
            {"id":"size","name":"size","values":[{"name":"a","properties":{}}]}]}"""
        val rejected = importConfig(fixture.ds, "default", body)
        assertTrue(rejected.bodyAsText().contains("display name of one axis"), rejected.bodyAsText())
        assertEquals(before, axisNames(model(fixture.appearance)))
    }

    // ── фикстуры ───────────────────────────────────────────────────────────────────────────────────

    private class Fixture(val ds: String, val component: String, val appearance: String)

    private suspend fun fixture(): Fixture {
        val ds = id(post("/api/design-systems", """{"name":"alpha","projectName":"alpha"}""").bodyAsText())
        selectedDesignSystemId = ds
        val component =
            id(
                post(
                    "/api/design-systems/catalog/components",
                    """{"name":"Button","platform":"compose"}""",
                ).bodyAsText(),
            )
        post("/api/design-systems/catalog/components", """{"name":"Child","platform":"compose"}""")
        val imported = importConfig(ds, "default", config("view", "size"))
        assertEquals(HttpStatusCode.OK, imported.status, imported.bodyAsText())
        return Fixture(ds, component, appearanceNamed("default"))
    }

    private suspend fun importChild(ds: String): String {
        // Первое оформление компонента — конфигурация по умолчанию и не удаляется, поэтому цель — второе.
        val main = importConfig(ds, "child-main", config("view", "size"), component = "child")
        assertEquals(HttpStatusCode.OK, main.status, main.bodyAsText())
        val target = importConfig(ds, "child", config("view", "size", values = listOf("x", "y")), component = "child")
        assertEquals(HttpStatusCode.OK, target.status, target.bodyAsText())
        return appearanceNamed("child")
    }

    private fun config(scheme: String, size: String, values: List<String> = listOf("a", "b")): String {
        val sizeValues = values.joinToString(",") { """{"name":"$it","properties":{}}""" }
        return """{"colorSchemeVariationId":"$scheme","invariants":{},"variations":[
            {"id":"$scheme","name":"$scheme","values":[{"name":"default","properties":{}}]},
            {"id":"$size","name":"$size","values":[$sizeValues]}]}"""
    }

    private suspend fun importConfig(
        ds: String,
        style: String,
        config: String,
        component: String = "button",
    ): HttpResponse = post(
        "/api/design-systems/$ds/component-config/import",
        """{"platform":"compose","meta":{"name":"fixture","source":"kotlin-test"},
           "dryRun":false,"components":[{"componentName":"$component","styleName":"$style","config":$config}]}""",
    )

    private suspend fun property(name: String, type: String, component: String = "Button"): String {
        val componentId = query("SELECT id FROM components WHERE name = '$component'")
        val existing = query(
            "SELECT coalesce((SELECT id::text FROM properties " +
                "WHERE component_id = '$componentId' AND name = '$name'), '')",
        )
        if (existing.isNotEmpty()) return existing
        val response =
            post(
                "/api/design-systems/catalog/properties",
                """{"componentId":"$componentId","name":"$name","type":"$type"}""",
            )
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        return id(response.bodyAsText())
    }

    private suspend fun duplicate(appearance: String, name: String): String {
        val response =
            post(
                "/api/design-systems/$selectedDesignSystemId/appearances/$appearance/duplicate",
                """{"name":"$name"}""",
            )
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        return id(response.bodyAsText())
    }

    /** Публикует активный черновик, чтобы последующие правки журналировались как изменения опубликованного. */
    private suspend fun publish(ds: String) {
        val draft = "SELECT %s FROM design_system_versions WHERE design_system_id = '$ds' AND status = 'draft'"
        val response = post(
            "/api/design-systems/$ds/versions",
            """{"draftId":"${query(draft.format("id::text"))}",""" +
                """"draftRevision":${query(draft.format("resolved_draft_revision(id)::text"))},""" +
                """"version":"2.0.0","changelog":"fixture"}""",
            key = "publish-$ds",
        )
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
    }

    private fun reference(target: String, vararg styles: String): String =
        """{"targetAppearanceId":"$target","styleIds":[${styles.joinToString(",") { "\"$it\"" }}]}"""

    private fun latestAppearances() = "SELECT * FROM (SELECT DISTINCT ON (appearance_id) * FROM appearance_revisions " +
        "ORDER BY appearance_id, version_sequence_number DESC) latest WHERE NOT deleted"

    private fun appearanceNamed(name: String) =
        query("SELECT appearance_id FROM (${latestAppearances()}) a WHERE name = '$name'")

    private fun latestPaths(entityId: String) = query(
        "SELECT string_agg(path, ',') FROM entity_edit_paths WHERE entity_id = '$entityId' AND last_revision = " +
            "(SELECT max(last_revision) FROM entity_edit_paths WHERE entity_id = '$entityId')",
    )

    // ── чтение ответов ─────────────────────────────────────────────────────────────────────────────

    private suspend fun model(appearance: String): JsonObject {
        val response = get("/api/design-systems/$selectedDesignSystemId/appearances/$appearance/editor-model")
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return json.parseToJsonElement(response.bodyAsText()).jsonObject
    }

    private suspend fun propertyValues(appearance: String): List<JsonObject> =
        model(appearance).getValue("propertyValues").jsonArray.map { it.jsonObject }

    private suspend fun valuesOf(appearance: String, property: String, style: String): List<JsonObject> =
        propertyValues(appearance).filter { value ->
            val styles = value.getValue("styleIds").jsonArray.map { it.jsonPrimitive.content }
            value.string("propertyId") == property && styles == listOf(style)
        }

    private fun JsonObject.states(): List<String> = getValue("states").jsonArray.map { it.jsonPrimitive.content }

    private suspend fun setValue(
        appearance: String,
        property: String,
        styles: List<String>,
        value: String? = null,
        states: List<String> = emptyList(),
        token: String? = null,
        type: String? = null,
        reference: String? = null,
    ): HttpResponse {
        fun list(items: List<String>) = items.joinToString(",") { "\"$it\"" }
        val body = buildString {
            append("""{"propertyId":"$property","styleIds":[${list(styles)}],"states":[${list(states)}]""")
            value?.let { append(""","value":"$it"""") }
            token?.let { append(""","tokenId":"$it"""") }
            type?.let { append(""","type":"$it"""") }
            reference?.let { append(""","reference":$it""") }
            append("}")
        }
        return put("/api/design-systems/$selectedDesignSystemId/appearances/$appearance/property-values", body)
    }

    private suspend fun changes(ds: String): List<JsonObject> {
        val response = get("/api/design-systems/$ds/changes")
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val body = json.parseToJsonElement(response.bodyAsText())
        val array = (body as? JsonArray) ?: body.jsonObject.getValue("changes").jsonArray
        return array.map { it.jsonObject }
    }

    private suspend fun revert(ds: String, change: JsonObject): HttpResponse {
        val group = journalGroupRevertCommand(ds, change) { path ->
            json.parseToJsonElement(get(path).bodyAsText()).jsonObject
        }
        if (group != null) return post(group.path, group.body, "group-${change.string("changeId")}")
        return service.builder.client.post("/api/design-systems/$ds/changes/revert-by-address") {
            actor()
            contentType(ContentType.Application.Json)
            setBody(
                """{"draftId":"${change.string(
                    "versionId",
                )}","targets":[{"entityType":"${change.string(
                    "entityType",
                )}","entityId":"${change.string(
                    "entityId",
                )}","expectedRevision":${change.getValue("editRevision")}}]}""",
            )
            header("Idempotency-Key", "revert-${change.string("changeId")}")
        }
    }

    private fun axisNames(model: JsonObject) = model.getValue("axes").jsonArray.map { it.jsonObject.string("name") }

    private fun axis(model: JsonObject, name: String): JsonObject =
        model.getValue("axes").jsonArray.map { it.jsonObject }.single { it.string("name") == name }

    private fun axisOf(model: JsonObject, name: String): String = axis(model, name).string("id")

    private fun valueNames(model: JsonObject, axis: String): List<String> =
        axis(model, axis).getValue("values").jsonArray.map { it.jsonObject.string("name") }

    private fun valueRow(model: JsonObject, axis: String, value: String): JsonObject =
        axis(model, axis).getValue("values").jsonArray.map { it.jsonObject }.single { it.string("name") == value }

    private fun valueOf(model: JsonObject, axis: String, value: String): String =
        valueRow(model, axis, value).string("id")

    private fun styleOf(model: JsonObject, axis: String, value: String): String =
        valueRow(model, axis, value).string("styleId")

    private suspend fun exportedAxisNames(ds: String, style: String): List<String> {
        val response = post("/api/design-systems/$ds/component-config/export", """{"platform":"compose"}""")
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val config = json.parseToJsonElement(response.bodyAsText()).jsonObject.getValue("components").jsonArray
            .map { it.jsonObject }
            .single { it.string("componentName").equals("Button", true) && it.string("styleName") == style }
            .getValue("config").jsonObject
        return config.getValue("variations").jsonArray.map { it.jsonObject.string("name") }
    }

    private suspend fun code(response: HttpResponse): String {
        val body = response.bodyAsText()
        val parsed = json.parseToJsonElement(body).jsonObject
        return parsed["code"]?.jsonPrimitive?.content ?: parsed["error"]?.jsonPrimitive?.content ?: body
    }

    private fun JsonObject.string(name: String): String =
        getValue(name).let { if (it is JsonNull) "" else it.jsonPrimitive.content }

    // ── harness ────────────────────────────────────────────────────────────────────────────────────

    private class Service(val postgres: IsolatedPostgresDatabase, val builder: ApplicationTestBuilder)

    private lateinit var service: Service

    private fun withService(body: suspend AppearanceEditorHttpPostgresIntegrationTest.() -> Unit) {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication(postgres) {
                application { partialCatalogModule(configuration(postgres)) }
                service = Service(postgres, this)
                kotlinx.coroutines.runBlocking { body() }
            }
        }
    }

    private suspend fun post(path: String, body: String, key: String? = null) = service.builder.client.post(path) {
        actor()
        key?.let { header("Idempotency-Key", it) }
        contentType(ContentType.Application.Json)
        setBody(body)
    }.also { response ->
        if ((path.startsWith("/api/design-systems/catalog/") || path == "/api/design-systems") &&
            response.status.value < 300
        ) {
            importFixtureCore(service.postgres)
        }
    }

    private suspend fun put(path: String, body: String) = service.builder.client.put(path) {
        actor()
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun patch(path: String, body: String, base: Long? = null) = service.builder.client.patch(path) {
        actor()
        base?.let { header("X-DS-Base-Revision", it) }
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun delete(path: String, key: String? = null) = service.builder.client.delete(path) {
        actor()
        key?.let { header("Idempotency-Key", it) }
    }

    private suspend fun get(path: String) = service.builder.client.get(path) { actor() }

    private fun HttpRequestBuilder.actor(admin: Boolean = true, role: String = "viewer") {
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

    private fun id(body: String): String = json.parseToJsonElement(body).jsonObject.getValue("id").jsonPrimitive.content

    private fun query(sql: String): String = DriverManager.getConnection(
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

    private companion object {
        const val MISSING_ID = "00000000-0000-0000-0000-000000000001"
    }
}
