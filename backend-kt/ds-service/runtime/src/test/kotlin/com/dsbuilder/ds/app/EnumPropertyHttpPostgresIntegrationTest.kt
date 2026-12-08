@file:Suppress("ktlint:standard:max-line-length")

package com.dsbuilder.ds.app

import io.ktor.client.request.HttpRequestBuilder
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
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Свойство `enum` — рантайм-проп ядра (change split-web-runtime-props): миграции V34/V35, ручки модели свойств,
 * список в снимке релиза Core, проверка значения по выбранному Core на всех путях записи, проблема совместимости
 * `CORE_ENUM_VALUE_UNAVAILABLE` и SQL отката.
 */
@Suppress("LargeClass", "TooManyFunctions")
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class EnumPropertyHttpPostgresIntegrationTest {
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var ds: String

    // ── миграции ───────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `the migrations add the enum type and a list only enum properties carry`() = withService {
        assertTrue(
            "enum" in query("SELECT string_agg(e.enumlabel, ',') FROM pg_enum e JOIN pg_type t ON t.oid = e.enumtypid WHERE t.typname = 'property_type'").split(','),
        )
        val component =
            query("INSERT INTO components (name, description, platform) VALUES ('Probe', '', 'web') RETURNING id")
        execute(
            "INSERT INTO properties (component_id, name, type, enum_values) VALUES ('$component', 'ok', 'enum', ARRAY['a','b'])",
        )
        listOf(
            "INSERT INTO properties (component_id, name, type) VALUES ('$component', 'bare', 'enum')",
            "INSERT INTO properties (component_id, name, type, enum_values) VALUES ('$component', 'empty', 'enum', ARRAY[]::text[])",
            "INSERT INTO properties (component_id, name, type, enum_values) VALUES ('$component', 'foreign', 'value', ARRAY['a'])",
        ).forEach { sql ->
            val failure = runCatching { execute(sql) }.exceptionOrNull()
            assertTrue(failure?.message.orEmpty().contains("properties_enum_values_check"), sql)
        }
    }

    // ── ручки модели свойств ─────────────────────────────────────────────────────────────────────

    @Test
    fun `property routes require values for enum refuse them elsewhere and check the default`() = withService {
        val component = component("Button")
        val path = "/api/design-systems/catalog/properties"
        fun body(
            type: String,
            extra: String,
        ) = """{"componentId":"$component","name":"labelPlacement","type":"$type"$extra}"""
        assertEquals(HttpStatusCode.BadRequest, post(path, body("enum", "")).status)
        assertEquals(HttpStatusCode.BadRequest, post(path, body("enum", ""","values":[]""")).status)
        assertEquals(HttpStatusCode.BadRequest, post(path, body("color", ""","values":["a"]""")).status)
        val outside = post(path, body("enum", ""","values":["none","outer"],"defaultValue":"left""""))
        assertEquals(HttpStatusCode.BadRequest, outside.status)
        assertEquals("invalid_enum_declaration", code(outside))
        assertEquals("0", query("SELECT count(*) FROM properties WHERE name = 'labelPlacement'"))

        val created = post(path, body("enum", ""","values":["none","outer","inner"],"defaultValue":"outer""""))
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val property = obj(created)
        assertEquals("enum", property.text("type"))
        assertEquals(listOf("none", "outer", "inner"), property.strings("values"))
        assertEquals("outer", property.text("defaultValue"))
        val id = property.text("id")
        val read = obj(get("$path/$id"))
        assertEquals(listOf("none", "outer", "inner"), read.strings("values"))
        val padding = obj(post(path, """{"componentId":"$component","name":"padding","type":"dimension"}"""))
        assertFalse("values" in padding, padding.toString())

        val narrowed = patch("$path/$id", """{"values":["none","outer"]}""")
        assertEquals(HttpStatusCode.OK, narrowed.status, narrowed.bodyAsText())
        assertEquals(listOf("none", "outer"), obj(narrowed).strings("values"))
        assertEquals("invalid_enum_declaration", code(patch("$path/$id", """{"defaultValue":"inner"}""")))
        assertEquals("invalid_enum_declaration", code(patch("$path/${padding.text("id")}", """{"values":["a"]}""")))
        // Тип без значений меняется свободно, а список при уходе с `enum` снимается.
        val retyped = patch("$path/$id", """{"type":"value","defaultValue":"12"}""")
        assertEquals(HttpStatusCode.OK, retyped.status, retyped.bodyAsText())
        assertFalse("values" in obj(retyped))
        assertEquals("invalid_enum_declaration", code(patch("$path/$id", """{"type":"enum"}""")))
    }

    @Test
    fun `the type and the list of a Core release property change only with a new release`() = withService {
        val fixture = fixture()
        val labelPlacement = enumProperty()
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, labelPlacement, emptyList(), value = "none").status,
        )
        val path = "/api/design-systems/catalog/properties/$labelPlacement"
        // Свойство входит в снимок релиза: 409 раньше проверки значений, которая дала бы 400.
        listOf(
            """{"type":"value","values":null}""",
            """{"values":["none","outer"]}""",
        ).forEach { body ->
            val refused = patch(path, body)
            assertEquals(HttpStatusCode.Conflict, refused.status, refused.bodyAsText())
            assertEquals("CORE_RELEASE_PROPERTY_IMMUTABLE", code(refused))
        }
        val padding = property("padding", "dimension")
        val toEnum = patch("/api/design-systems/catalog/properties/$padding", """{"type":"enum","values":["a"]}""")
        assertEquals(HttpStatusCode.Conflict, toEnum.status, toEnum.bodyAsText())
        assertEquals("CORE_RELEASE_PROPERTY_IMMUTABLE", code(toEnum))
        assertEquals(
            "enum|{none,outer,inner}",
            query("SELECT type::text || '|' || enum_values::text FROM properties WHERE id = '$labelPlacement'"),
        )

        // Вне релизов действует правило объявления: тип свойства со значениями не пересекает `enum`.
        val gap = obj(
            post(
                "/api/design-systems/catalog/properties",
                """{"componentId":"${fixture.component}","name":"gap","type":"dimension"}""",
            ),
        ).text("id")
        execute(
            "INSERT INTO invariant_property_values (id, property_id, design_system_id, component_id, appearance_id) " +
                "VALUES (gen_random_uuid(), '$gap', '$ds', '${fixture.component}', '${fixture.appearance}')",
        )
        assertEquals(
            "invalid_enum_declaration",
            code(patch("/api/design-systems/catalog/properties/$gap", """{"type":"enum","values":["a"]}""")),
        )
        assertEquals("dimension", query("SELECT type::text FROM properties WHERE id = '$gap'"))
    }

    // ── запись значений ─────────────────────────────────────────────────────────────────────────

    @Test
    fun `the editor writes an enum literal on a combination and refuses anything else without changes`() = withService {
        val fixture = fixture()
        val labelPlacement = enumProperty()
        val model = model(fixture.appearance)
        val combination = listOf(styleOf(model, "size", "a"), styleOf(model, "view", "default"))

        val written = setValue(fixture.appearance, labelPlacement, combination, value = "none")
        assertEquals(HttpStatusCode.OK, written.status, written.bodyAsText())
        val revisions = query("SELECT count(*) FROM style_combination_revisions")
        val changes = query("SELECT count(*) FROM entity_edit_paths")

        val left = setValue(fixture.appearance, labelPlacement, combination, value = "left")
        assertEquals(HttpStatusCode.BadRequest, left.status, left.bodyAsText())
        val error = obj(left)
        assertEquals("invalid_enum_value", error.text("code"))
        val details = error.getValue("details").jsonObject
        assertEquals("labelPlacement", details.text("property"))
        assertEquals("left", details.text("value"))
        assertEquals(listOf("none", "outer", "inner"), details.strings("allowed"))

        val token = query("SELECT id FROM tokens WHERE design_system_id = '$ds' LIMIT 1")
        val refused = listOf(
            setValue(fixture.appearance, labelPlacement, combination, token = token),
            setValue(fixture.appearance, labelPlacement, combination, value = "none", alpha = "0.5"),
            setValue(fixture.appearance, labelPlacement, combination, value = "none", adjustment = "2"),
            setValue(fixture.appearance, labelPlacement, combination, value = "none", states = listOf("pressed")),
        )
        assertEquals(
            listOf("tokenId", "alpha", "adjustment", "states"),
            refused.map {
                obj(it).getValue("details").jsonObject.text("field")
            },
        )
        refused.forEach { assertEquals("invalid_enum_value", code(it)) }
        assertEquals(revisions, query("SELECT count(*) FROM style_combination_revisions"))
        assertEquals(changes, query("SELECT count(*) FROM entity_edit_paths"))

        val exported = exportedConfig()
        val value = exported.getValue("variations").jsonArray.flatMap { it.jsonObject.getValue("values").jsonArray }
            .map { it.jsonObject }.first { "labelPlacement" in it.getValue("properties").jsonObject }
            .getValue("properties").jsonObject.getValue("labelPlacement").jsonObject
        assertEquals("enum", value.text("type"))
        assertEquals("none", value.text("value"))
    }

    @Test
    fun `autosave routes and style combinations check enum values on create and edit`() = withService {
        val fixture = fixture()
        val labelPlacement = enumProperty()
        val style = styleOf(model(fixture.appearance), "size", "a")
        val empty = EMPTY_STATE_SET
        val invariants = "/api/design-systems/$ds/invariant-property-values"
        fun invariant(value: String) = """{"propertyId":"$labelPlacement","componentId":"${fixture.component}",""" +
            """"appearanceId":"${fixture.appearance}","value":"$value","stateSetId":"$empty"}"""
        assertEquals("invalid_enum_value", code(post(invariants, invariant("left"))))
        val created = post(invariants, invariant("inner"))
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val row = obj(created).text("id")
        assertEquals("invalid_enum_value", code(patch("$invariants/$row", """{"value":"left"}""")))
        assertEquals("invalid_enum_value", code(patch("$invariants/$row", """{"alpha":"0.5"}""")))
        assertEquals(HttpStatusCode.OK, patch("$invariants/$row", """{"value":"outer"}""").status)

        val variations = "/api/design-systems/$ds/variation-property-values"
        fun variation(value: String) = """{"propertyId":"$labelPlacement","styleId":"$style",""" +
            """"appearanceId":"${fixture.appearance}","value":"$value","stateSetId":"$empty"}"""
        assertEquals("invalid_enum_value", code(post(variations, variation("left"))))
        assertEquals(HttpStatusCode.Created, post(variations, variation("none")).status)

        val combinations = "/api/design-systems/$ds/style-combinations"
        fun combination(value: String, extra: String = "") = """{"propertyId":"$labelPlacement",""" +
            """"appearanceId":"${fixture.appearance}","value":"$value","stateSetId":"$empty"$extra}"""
        assertEquals("invalid_enum_value", code(post(combinations, combination("left"))))
        assertEquals("invalid_enum_value", code(post(combinations, combination("none", ""","adjustment":"1""""))))
        val combo = post(combinations, combination("none"))
        assertEquals(HttpStatusCode.Created, combo.status, combo.bodyAsText())
        assertEquals(
            "invalid_enum_value",
            code(patch("$combinations/${obj(combo).text("id")}", """{"value":"left"}""")),
        )
    }

    @Test
    fun `a configuration import with an invalid enum value or a state is rejected naming the value`() = withService {
        val fixture = fixture()
        enumProperty()
        val before = query("SELECT count(*) FROM invariant_property_value_revisions")
        listOf(
            """{"type":"enum","value":"left"}""" to "left",
            """{"type":"enum","value":"none","states":[{"state":["pressed"],"value":"inner"}]}""" to "states",
        ).forEach { (property, mention) ->
            val response = importConfig(config(invariants = """{"labelPlacement":$property}"""))
            assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
            val reason = obj(response).getValue("rejected").jsonArray.single().jsonObject.text("reason")
            assertTrue("button.labelPlacement" in reason && mention in reason, reason)
        }
        assertEquals(before, query("SELECT count(*) FROM invariant_property_value_revisions"))
        val accepted = importConfig(config(invariants = """{"labelPlacement":{"type":"enum","value":"inner"}}"""))
        assertTrue(obj(accepted).getValue("rejected").jsonArray.isEmpty(), accepted.bodyAsText())
        assertEquals("inner", invariantValue("appearance_id = '${fixture.appearance}'"))
    }

    @Test
    fun `a duplicate copies valid enum values and refuses a value outside the list`() = withService {
        val fixture = fixture()
        val labelPlacement = enumProperty()
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, labelPlacement, emptyList(), value = "inner").status,
        )
        val path = "/api/design-systems/$ds/appearances/${fixture.appearance}/duplicate"
        val copy = post(path, """{"name":"copy"}""")
        assertEquals(HttpStatusCode.Created, copy.status, copy.bodyAsText())

        // Новый релиз сократил список: сохранённое значение стало недопустимым и копию не пропускает.
        assertEquals(HttpStatusCode.OK, importRelease("narrow", buttonRelease("""["none","outer"]""", "none")).status)
        selectRelease("narrow")
        val refused = post(path, """{"name":"second"}""")
        assertEquals("invalid_enum_value", code(refused))
    }

    // ── релиз Core ───────────────────────────────────────────────────────────────────────────────

    @Test
    fun `a Core release keeps its enum list and an earlier release never changes`() = withService {
        fixture()
        fun snapshot(version: String) = query(
            "SELECT p.enum_values::text || '|' || p.default_value FROM core_release_properties p " +
                "JOIN core_releases r ON r.id = p.release_id WHERE r.library_id = 'uikit-compose' " +
                "AND r.version = '$version' AND p.name = 'labelPlacement'",
        )
        fun normalized(version: String) =
            query(
                "SELECT normalized_meta::text FROM core_releases WHERE library_id = 'uikit-compose' AND version = '$version'",
            )
        val catalog = "SELECT enum_values::text || '|' || default_value FROM properties WHERE name = 'labelPlacement'"

        val first = importRelease("A", buttonRelease("""["none","outer","inner"]""", "outer"))
        assertEquals(HttpStatusCode.OK, first.status, first.bodyAsText())
        assertEquals(1, obj(first).getValue("createdProperties").jsonPrimitive.int)
        assertEquals("{none,outer,inner}|outer", snapshot("A"))
        assertEquals("{none,outer,inner}|outer", query(catalog))
        assertEquals(
            """["none", "outer", "inner"]""",
            query(
                "SELECT jsonb_path_query_first(normalized_meta, 'lax $.**.values')::text FROM core_releases " +
                    "WHERE library_id = 'uikit-compose' AND version = 'A'",
            ),
        )
        val releaseA = normalized("A")

        val second = importRelease("B", buttonRelease("""["none","outer"]""", "none"))
        assertEquals(HttpStatusCode.OK, second.status, second.bodyAsText())
        assertEquals(0, obj(second).getValue("createdProperties").jsonPrimitive.int)
        assertEquals("{none,outer}|none", snapshot("B"))
        assertEquals("{none,outer,inner}|outer", snapshot("A"))
        assertEquals(releaseA, normalized("A"))
        // Общий каталог список существующего свойства не меняет.
        assertEquals("{none,outer,inner}|outer", query(catalog))

        val releases = query("SELECT count(*) FROM core_releases")
        val changed = importRelease("A", buttonRelease("""["none","inner"]""", "none"))
        assertEquals(HttpStatusCode.Conflict, changed.status, changed.bodyAsText())
        assertEquals("CORE_RELEASE_IMMUTABLE", code(changed))
        assertEquals("{none,outer,inner}|outer", snapshot("A"))
        assertEquals(releaseA, normalized("A"))
        assertEquals("{none,outer,inner}|outer", query(catalog))

        // Нормализованная мета релиза без `enum` не получает ключа `values`, и повторный импорт совпадает.
        val plain = """[{"name":"Button","properties":[{"name":"padding","type":"dimension","platformNames":["padding"]}]}]"""
        val registered = importRelease("P", plain)
        assertEquals(HttpStatusCode.OK, registered.status, registered.bodyAsText())
        assertFalse("\"values\"" in normalized("P"), normalized("P"))
        val repeated = importRelease("P", plain)
        assertEquals(HttpStatusCode.OK, repeated.status, repeated.bodyAsText())
        assertEquals(obj(registered).text("releaseId"), obj(repeated).text("releaseId"))

        val count = query("SELECT count(*) FROM core_releases")
        val selection = query(
            "SELECT string_agg(r.release_id::text, ',') FROM design_system_version_core_releases r " +
                "JOIN design_system_versions v ON v.id = r.version_id WHERE v.design_system_id = '$ds'",
        )
        listOf(
            "bare" to """{"name":"bare","type":"enum","platformNames":["bare"]}""",
            "empty" to """{"name":"empty","type":"enum","platformNames":["empty"],"values":[]}""",
            "repeated" to """{"name":"repeated","type":"enum","platformNames":["repeated"],"values":["a","a"]}""",
            "outside" to """{"name":"outside","type":"enum","platformNames":["outside"],"values":["a"],"defaultValue":"b"}""",
        ).forEach { (name, property) ->
            val broken = importRelease(
                "X",
                buttonRelease(
                    """["none","outer"]""",
                    "none",
                    """,$property,{"name":"fine","type":"float","platformNames":["fine"]}""",
                ),
            )
            assertEquals(HttpStatusCode.UnprocessableEntity, broken.status, broken.bodyAsText())
            assertTrue("CORE_META_INVALID_PROPERTY: Button.$name: enum" in broken.bodyAsText(), broken.bodyAsText())
        }
        assertEquals(count, query("SELECT count(*) FROM core_releases"))
        assertEquals(
            "0",
            query("SELECT count(*) FROM properties WHERE name IN ('fine', 'bare', 'empty', 'repeated', 'outside')"),
        )
        assertEquals(
            selection,
            query(
                "SELECT string_agg(r.release_id::text, ',') FROM design_system_version_core_releases r " +
                    "JOIN design_system_versions v ON v.id = r.version_id WHERE v.design_system_id = '$ds'",
            ),
        )
    }

    @Test
    fun `a release with a shorter list blocks a stored value and writes follow the selected Core`() = withService {
        val fixture = fixture()
        assertEquals(
            HttpStatusCode.OK,
            importRelease("A", buttonRelease("""["none","outer","inner"]""", "outer")).status,
        )
        selectRelease("A")
        val labelPlacement = query("SELECT id FROM properties WHERE name = 'labelPlacement'")
        val model = model(fixture.appearance)
        val combination = listOf(styleOf(model, "size", "a"), styleOf(model, "view", "default"))
        val written = setValue(fixture.appearance, labelPlacement, combination, value = "inner")
        assertEquals(HttpStatusCode.OK, written.status, written.bodyAsText())
        assertEquals(0, compatibility().getValue("blockingCount").jsonPrimitive.int)

        assertEquals(HttpStatusCode.OK, importRelease("B", buttonRelease("""["none","outer"]""", "none")).status)
        selectRelease("B")
        val report = compatibility()
        assertEquals(1, report.getValue("blockingCount").jsonPrimitive.int, report.toString())
        val issue = report.getValue("items").jsonArray.single().jsonObject
        assertEquals("CORE_ENUM_VALUE_UNAVAILABLE", issue.text("code"))
        assertEquals("inner", issue.getValue("storedValue").jsonObject.text("literal"))
        val location = issue.getValue("location").jsonObject
        assertEquals(labelPlacement, location.text("propertyId"))
        assertEquals(combination.toSet(), location.strings("styleIds").toSet())
        val export = post("/api/design-systems/$ds/component-config/export", """{"platform":"compose"}""")
        assertEquals(HttpStatusCode.Conflict, export.status, export.bodyAsText())
        assertEquals("CORE_COMPATIBILITY_CONFLICT", code(export))

        // Запись идёт по списку выбранного Core, хотя общий каталог значение ещё содержит.
        assertEquals(
            "{none,outer,inner}",
            query("SELECT enum_values::text FROM properties WHERE id = '$labelPlacement'"),
        )
        val refused = setValue(fixture.appearance, labelPlacement, combination, value = "inner")
        assertEquals(HttpStatusCode.BadRequest, refused.status, refused.bodyAsText())
        assertEquals("invalid_enum_value", code(refused))
        assertEquals(listOf("none", "outer"), obj(refused).getValue("details").jsonObject.strings("allowed"))
        assertEquals(
            listOf("none", "outer"),
            obj(get("/api/design-systems/$ds/components/${fixture.component}/editor-bundle?platform=compose"))
                .getValue("properties").jsonArray.map { it.jsonObject }
                .single { it.text("id") == labelPlacement }.strings("values"),
        )

        val fixed = setValue(fixture.appearance, labelPlacement, combination, value = "outer")
        assertEquals(HttpStatusCode.OK, fixed.status, fixed.bodyAsText())
        assertEquals(0, compatibility().getValue("blockingCount").jsonPrimitive.int)
    }

    @Test
    fun `a value stored before the property became enum is blocked as a whole record`() = withService {
        val fixture = fixture()
        val plain = """[{"name":"Button","properties":[{"name":"labelPlacement","type":"value",""" +
            """"platformNames":["labelPlacement"]}]}]"""
        assertEquals(HttpStatusCode.OK, importRelease("A", plain).status)
        selectRelease("A")
        val labelPlacement = query("SELECT id FROM properties WHERE name = 'labelPlacement'")
        val model = model(fixture.appearance)
        val combination = listOf(styleOf(model, "size", "a"), styleOf(model, "view", "default"))
        val written = setValue(fixture.appearance, labelPlacement, combination, value = "inner", adjustment = "2")
        assertEquals(HttpStatusCode.OK, written.status, written.bodyAsText())
        assertEquals(0, compatibility().getValue("blockingCount").jsonPrimitive.int)

        // Литерал входит в список нового релиза, но поправку `enum` не принимает: отчёт проверяет запись целиком.
        assertEquals(
            HttpStatusCode.OK,
            importRelease("B", buttonRelease("""["none","outer","inner"]""", "outer")).status,
        )
        selectRelease("B")
        val report = compatibility()
        assertEquals(1, report.getValue("blockingCount").jsonPrimitive.int, report.toString())
        val issue = report.getValue("items").jsonArray.single().jsonObject
        assertEquals("CORE_ENUM_VALUE_UNAVAILABLE", issue.text("code"))
        assertEquals("inner", issue.getValue("storedValue").jsonObject.text("literal"))
        assertEquals(labelPlacement, issue.getValue("location").jsonObject.text("propertyId"))

        val fixed = setValue(fixture.appearance, labelPlacement, combination, value = "inner")
        assertEquals(HttpStatusCode.OK, fixed.status, fixed.bodyAsText())
        assertEquals(0, compatibility().getValue("blockingCount").jsonPrimitive.int)
    }

    @Test
    fun `a platform adjustment of an enum value is refused on write and blocks a duplicate`() = withService {
        val adjusted = adjustedEnumValues()
        val adjustments = "SELECT count(*) FROM %s_platform_param_adjustment_revisions"
        val stored = listOf("invariant", "variation").map { query(adjustments.format(it)) }
        assertEquals("invalid_enum_value", code(post(adjusted.duplicate, """{"name":"copy"}""")))
        val invariants = "/api/design-systems/$ds/invariant-platform-param-adjustments"
        val variations = "/api/design-systems/$ds/variation-platform-param-adjustments"
        assertEquals(
            "invalid_enum_value",
            code(post(invariants, """{"ipvId":"${adjusted.ipv}","platformParamId":"${adjusted.param}","value":"3"}""")),
        )
        assertEquals(
            "invalid_enum_value",
            code(patch("$invariants/${adjusted.invariantAdjustment}", """{"value":"3"}""")),
        )
        assertEquals(
            "invalid_enum_value",
            code(post(variations, """{"vpvId":"${adjusted.vpv}","platformParamId":"${adjusted.param}","value":"3"}""")),
        )
        assertEquals(
            "invalid_enum_value",
            code(patch("$variations/${adjusted.variationAdjustment}", """{"value":"3"}""")),
        )
        assertEquals(stored, listOf("invariant", "variation").map { query(adjustments.format(it)) })
    }

    @Test
    fun `an inspector autosave of an enum literal removes platform adjustments`() = withService {
        val adjusted = adjustedEnumValues()
        // Инспектор правит существующие значения через PATCH строки значения.
        val invariant =
            patch("/api/design-systems/$ds/invariant-property-values/${adjusted.ipv}", """{"value":"outer"}""")
        assertEquals(HttpStatusCode.OK, invariant.status, invariant.bodyAsText())
        assertEquals("0", adjusted.count("invariant", "ipv_id", adjusted.ipv))
        assertEquals("1", adjusted.count("variation", "vpv_id", adjusted.vpv))
        // Поправка вариации всё ещё блокирует дублирование: ветка вариаций проверяется отдельно.
        assertEquals("invalid_enum_value", code(post(adjusted.duplicate, """{"name":"copy"}""")))
        // Тот же литерал без изменения значения тоже снимает поправку.
        val variation =
            patch("/api/design-systems/$ds/variation-property-values/${adjusted.vpv}", """{"value":"none"}""")
        assertEquals(HttpStatusCode.OK, variation.status, variation.bodyAsText())
        assertEquals("0", adjusted.count("variation", "vpv_id", adjusted.vpv))
        val copy = post(adjusted.duplicate, """{"name":"copy"}""")
        assertEquals(HttpStatusCode.Created, copy.status, copy.bodyAsText())
    }

    @Test
    fun `an editor write of an enum literal removes platform adjustments`() = withService {
        val adjusted = adjustedEnumValues()
        assertEquals(
            HttpStatusCode.OK,
            setValue(adjusted.appearance, adjusted.property, emptyList(), value = "outer").status,
        )
        assertEquals("0", adjusted.count("invariant", "ipv_id", adjusted.ipv))
        assertEquals(
            HttpStatusCode.OK,
            setValue(adjusted.appearance, adjusted.property, listOf(adjusted.style), value = "none").status,
        )
        assertEquals("0", adjusted.count("variation", "vpv_id", adjusted.vpv))
        val copy = post(adjusted.duplicate, """{"name":"copy"}""")
        assertEquals(HttpStatusCode.Created, copy.status, copy.bodyAsText())
    }

    // ── откат ───────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `the rollback script turns enum into value and keeps stored values`() = withService {
        val fixture = fixture()
        val labelPlacement = enumProperty()
        val padding = property("padding", "dimension")
        val model = model(fixture.appearance)
        val combination = listOf(styleOf(model, "size", "a"), styleOf(model, "view", "default"))
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, labelPlacement, combination, value = "none").status,
        )
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, labelPlacement, emptyList(), value = "outer").status,
        )
        assertEquals(HttpStatusCode.OK, setValue(fixture.appearance, padding, emptyList(), value = "4").status)
        publish()

        val script = requireNotNull(
            javaClass.getResourceAsStream("/dsbuilder/ds/db/rollback/split-web-runtime-props.sql"),
        )
            .bufferedReader().use { it.readText() }
        DriverManager.getConnection(
            service.postgres.jdbcUrl,
            service.postgres.username,
            service.postgres.password,
        ).use { connection ->
            connection.autoCommit = false
            connection.createStatement().use { it.execute(script) }
            connection.commit()
        }

        assertEquals("0", query("SELECT count(*) FROM properties WHERE type = 'enum' OR enum_values IS NOT NULL"))
        assertEquals("0", query("SELECT count(*) FROM core_release_properties WHERE type = 'enum'"))
        assertEquals("value", query("SELECT type::text FROM properties WHERE id = '$labelPlacement'"))
        assertEquals("outer", invariantValue("property_id = '$labelPlacement'"))
        assertEquals("4", invariantValue("property_id = '$padding'"))
        assertEquals("1", query("SELECT count(*) FROM style_combinations WHERE property_id = '$labelPlacement'"))
        // Ограничения списка из `V35` остаются: после повторной выкатки Flyway их не вернул бы.
        assertEquals(
            "core_release_properties_enum_values_check,properties_enum_values_check",
            query(
                "SELECT string_agg(conname, ',' ORDER BY conname) FROM pg_constraint " +
                    "WHERE conname IN ('properties_enum_values_check', 'core_release_properties_enum_values_check')",
            ),
        )
        // Триггер неизменяемости снимка релиза снова включён.
        val update = runCatching {
            execute("UPDATE core_release_properties SET description = 'x'")
        }.exceptionOrNull()
        assertTrue(update?.message.orEmpty().contains("CORE_RELEASE_IMMUTABLE"), update?.message)
    }

    // ── фикстуры ───────────────────────────────────────────────────────────────────────────────

    private class AdjustedEnum(
        val appearance: String,
        val property: String,
        val style: String,
        val param: String,
        val ipv: String,
        val vpv: String,
        val invariantAdjustment: String,
        val variationAdjustment: String,
        val duplicate: String,
        val count: (String, String, String) -> String,
    )

    /**
     * `labelPlacement` с платформенными поправками у инварианта `inner` и стиля `size: a` со значением `none`:
     * поправки созданы, пока свойство было `value`, затем выбран релиз, где оно `enum` с этими литералами.
     */
    private suspend fun adjustedEnumValues(): AdjustedEnum {
        val fixture = fixture()
        val plain = """[{"name":"Button","properties":[{"name":"labelPlacement","type":"value",""" +
            """"platformNames":["labelPlacement"]}]}]"""
        assertEquals(HttpStatusCode.OK, importRelease("A", plain).status)
        selectRelease("A")
        val labelPlacement = query("SELECT id FROM properties WHERE name = 'labelPlacement'")
        val param = query("SELECT id FROM property_platform_params WHERE property_id = '$labelPlacement' LIMIT 1")
        val style = styleOf(model(fixture.appearance), "size", "a")
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, labelPlacement, emptyList(), value = "inner").status,
        )
        assertEquals(
            HttpStatusCode.OK,
            setValue(fixture.appearance, labelPlacement, listOf(style), value = "none").status,
        )
        val ipv = query("SELECT id FROM invariant_property_values WHERE property_id = '$labelPlacement'")
        val vpv = query("SELECT id FROM variation_property_values WHERE property_id = '$labelPlacement'")
        val invariant = post(
            "/api/design-systems/$ds/invariant-platform-param-adjustments",
            """{"ipvId":"$ipv","platformParamId":"$param","value":"2"}""",
        )
        assertEquals(HttpStatusCode.Created, invariant.status, invariant.bodyAsText())
        val variation = post(
            "/api/design-systems/$ds/variation-platform-param-adjustments",
            """{"vpvId":"$vpv","platformParamId":"$param","value":"2"}""",
        )
        assertEquals(HttpStatusCode.Created, variation.status, variation.bodyAsText())
        assertEquals(
            HttpStatusCode.OK,
            importRelease("B", buttonRelease("""["none","outer","inner"]""", "outer")).status,
        )
        selectRelease("B")
        return AdjustedEnum(
            fixture.appearance,
            labelPlacement,
            style,
            param,
            ipv,
            vpv,
            obj(invariant).text("id"),
            obj(variation).text("id"),
            "/api/design-systems/$ds/appearances/${fixture.appearance}/duplicate",
        ) { kind, column, id -> query("SELECT count(*) FROM ${kind}_platform_param_adjustments WHERE $column = '$id'") }
    }

    private class Fixture(val component: String, val appearance: String)

    private suspend fun fixture(): Fixture {
        ds = obj(post("/api/design-systems", """{"name":"alpha","projectName":"alpha"}""")).text("id")
        val component = component("Button")
        importFixtureCore(service.postgres)
        val imported = importConfig(config())
        assertEquals(HttpStatusCode.OK, imported.status, imported.bodyAsText())
        return Fixture(component, appearanceNamed("default"))
    }

    private suspend fun component(name: String): String =
        obj(post("/api/design-systems/catalog/components", """{"name":"$name","platform":"compose"}""")).text("id")

    private fun config(invariants: String = "{}") = """{"colorSchemeVariationId":"view","invariants":$invariants,"variations":[
        {"id":"view","name":"view","values":[{"name":"default","properties":{}}]},
        {"id":"size","name":"size","values":[{"name":"a","properties":{}},{"name":"b","properties":{}}]}]}"""

    private suspend fun importConfig(config: String): HttpResponse = post(
        "/api/design-systems/$ds/component-config/import",
        """{"platform":"compose","meta":{"name":"fixture","source":"kotlin-test"},
           "dryRun":false,"components":[{"componentName":"button","styleName":"default","config":$config}]}""",
    )

    private suspend fun enumProperty(): String {
        val response = post(
            "/api/design-systems/catalog/properties",
            """{"componentId":"${query("SELECT id FROM components WHERE name = 'Button'")}","name":"labelPlacement",
               "type":"enum","values":["none","outer","inner"],"defaultValue":"outer"}""",
        )
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        importFixtureCore(service.postgres)
        return obj(response).text("id")
    }

    private suspend fun property(name: String, type: String): String {
        val response = post(
            "/api/design-systems/catalog/properties",
            """{"componentId":"${query(
                "SELECT id FROM components WHERE name = 'Button'",
            )}","name":"$name","type":"$type"}""",
        )
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        importFixtureCore(service.postgres)
        return obj(response).text("id")
    }

    private suspend fun publish() {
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

    /** Последняя редакция значения инварианта по условию [where] на устойчивой строке. */
    private fun invariantValue(where: String) = query(
        "SELECT r.value FROM invariant_property_value_revisions r JOIN invariant_property_values v " +
            "ON v.id = r.invariant_property_value_id WHERE v.$where ORDER BY r.version_sequence_number DESC LIMIT 1",
    )

    private fun appearanceNamed(name: String) = query(
        "SELECT appearance_id FROM (SELECT DISTINCT ON (appearance_id) * FROM appearance_revisions " +
            "ORDER BY appearance_id, version_sequence_number DESC) a WHERE NOT deleted AND name = '$name'",
    )

    private suspend fun model(appearance: String): JsonObject =
        obj(get("/api/design-systems/$ds/appearances/$appearance/editor-model"))

    private fun styleOf(model: JsonObject, axis: String, value: String): String =
        model.getValue("axes").jsonArray.map { it.jsonObject }.single { it.text("name") == axis }
            .getValue("values").jsonArray.map { it.jsonObject }.single { it.text("name") == value }.text("styleId")

    private suspend fun exportedConfig(): JsonObject {
        val response = post("/api/design-systems/$ds/component-config/export", """{"platform":"compose"}""")
        return obj(response).getValue("components").jsonArray.map { it.jsonObject }
            .single { it.text("styleName") == "default" }.getValue("config").jsonObject
    }

    @Suppress("LongParameterList")
    private suspend fun setValue(
        appearance: String,
        property: String,
        styles: List<String>,
        value: String? = null,
        states: List<String> = emptyList(),
        token: String? = null,
        alpha: String? = null,
        adjustment: String? = null,
    ): HttpResponse {
        fun list(items: List<String>) = items.joinToString(",") { "\"$it\"" }
        val body = buildString {
            append("""{"propertyId":"$property","styleIds":[${list(styles)}],"states":[${list(states)}]""")
            value?.let { append(""","value":"$it"""") }
            token?.let { append(""","tokenId":"$it"""") }
            alpha?.let { append(""","alpha":"$it"""") }
            adjustment?.let { append(""","adjustment":"$it"""") }
            append("}")
        }
        return put("/api/design-systems/$ds/appearances/$appearance/property-values", body)
    }

    /** Мета релиза с `Button.labelPlacement` типа `enum`; [extra] дописывает свойства через запятую. */
    private fun buttonRelease(values: String, default: String, extra: String = "") =
        """[{"name":"Button","properties":[{"name":"labelPlacement","type":"enum","platformNames":["labelPlacement"],""" +
            """"values":$values,"defaultValue":"$default"}$extra]}]"""

    private suspend fun importRelease(version: String, components: String): HttpResponse =
        post("/api/admin/component-config/import-api-meta", coreReleasePayload(version, components))

    /** Выбирает в черновике ДС релиз `uikit-compose` версии [version] через настройки Core. */
    private suspend fun selectRelease(version: String) {
        val release = query("SELECT id FROM core_releases WHERE library_id = 'uikit-compose' AND version = '$version'")
        val draft = query("SELECT id FROM design_system_versions WHERE design_system_id = '$ds' AND status = 'draft'")
        val revision = query("SELECT core_selection_revision FROM design_system_versions WHERE id = '$draft'")
        val selected = put(
            "/api/design-systems/$ds/core-settings/compose",
            """{"channel":"stable","releaseId":"$release","expectedDraftId":"$draft",""" +
                """"expectedCoreSelectionRevision":$revision}""",
        )
        assertEquals(HttpStatusCode.OK, selected.status, selected.bodyAsText())
    }

    private suspend fun compatibility(): JsonObject {
        val response = get("/api/design-systems/$ds/compatibility")
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return obj(response)
    }

    private suspend fun obj(response: HttpResponse): JsonObject =
        json.parseToJsonElement(response.bodyAsText()).jsonObject

    private suspend fun code(response: HttpResponse): String {
        val parsed = obj(response)
        return parsed["code"]?.jsonPrimitive?.content ?: parsed["error"]?.toString() ?: response.bodyAsText()
    }

    private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content

    private fun JsonObject.strings(name: String): List<String> = getValue(
        name,
    ).jsonArray.map { it.jsonPrimitive.content }

    // ── harness ────────────────────────────────────────────────────────────────────────────────────

    private class Service(val postgres: IsolatedPostgresDatabase, val builder: ApplicationTestBuilder)

    private lateinit var service: Service

    private fun withService(body: suspend EnumPropertyHttpPostgresIntegrationTest.() -> Unit) {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication {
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
    }

    private suspend fun put(path: String, body: String) = service.builder.client.put(path) {
        actor()
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun patch(path: String, body: String) = service.builder.client.patch(path) {
        actor()
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun get(path: String) = service.builder.client.get(path) { actor() }

    private fun HttpRequestBuilder.actor() {
        header("X-Actor-Type", "user")
        header("X-User-Id", "integration-admin")
        header("X-Project-Id", "global")
        header("X-System-Admin", "true")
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

    private fun execute(sql: String) = DriverManager.getConnection(
        service.postgres.jdbcUrl,
        service.postgres.username,
        service.postgres.password,
    ).use { connection -> connection.createStatement().use { it.execute(sql) } }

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
        const val EMPTY_STATE_SET = "00000000-0000-4000-8000-0000000000ff"
    }
}
