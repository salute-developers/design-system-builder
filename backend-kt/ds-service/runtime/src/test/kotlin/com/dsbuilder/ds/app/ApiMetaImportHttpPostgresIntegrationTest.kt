package com.dsbuilder.ds.app

import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import java.sql.DriverManager
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The administrative API-meta import served by ds-service (change move-import-api-meta-to-ds-service):
 * access, body contract, additive writes, platform identity, deprecation of platform names and the journal.
 */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class ApiMetaImportHttpPostgresIntegrationTest {
    private val json = Json { ignoreUnknownKeys = false }

    @Test
    fun `only a trusted system administrator is admitted and the role is checked before the body`() = withService {
        assertEquals(HttpStatusCode.OK, importMeta(body("compose", dryRun = true)).status)
        assertEquals(HttpStatusCode.Forbidden, importMeta(body("compose"), admin = false).status)
        // a refused caller never gets a 400 for a malformed body
        assertEquals(HttpStatusCode.Forbidden, importMeta("{}", admin = false).status)
        val noHeaders = service.builder.client.post(PATH) {
            contentType(ContentType.Application.Json)
            setBody(body("compose"))
        }
        assertEquals(HttpStatusCode.Forbidden, noHeaders.status)
        val notTrue = service.builder.client.post(PATH) {
            actor(administrator = true)
            header("X-System-Admin", "yes")
            contentType(ContentType.Application.Json)
            setBody(body("compose"))
        }
        assertEquals(HttpStatusCode.Forbidden, notTrue.status)
        assertEquals(0, count("components"))
    }

    @Test
    fun `the body contract is enforced`() = withService {
        val bad = listOf(
            "{}",
            """{"platform":"android","components":[{"name":"A"}]}""",
            """{"platform":"compose","components":[]}""",
            """{"platform":"compose","components":[{"name":"","properties":[]}]}""",
            component("compose", """{"name":"x","type":"color"}"""),
            component("compose", """{"name":"x","type":"color","platformNames":[]}"""),
            component("compose", prop("x", "color", """[{"name":"x","deprecated":{"message":5}}]""")),
            component("compose", """{"name":"x","type":"color","platformNames":[{"deprecated":{"message":"m"}}]}"""),
        )
        bad.forEach { assertEquals(HttpStatusCode.BadRequest, importMeta(it).status, it) }
        val ok = importMeta(
            component("compose", prop("x", "color", """[{"name":"x","deprecated":{"message":""}}]""")),
        )
        assertEquals(HttpStatusCode.OK, ok.status, ok.bodyAsText())
    }

    @Test
    fun `creates components properties states and names and a repeat creates nothing`() = withService {
        val request = body(
            "compose",
            dryRun = false,
            components = """[{"name":"Avatar","states":["hovered","pressed"],"properties":[
                {"name":"shape","type":"shape","platformNames":["shape"]},
                {"name":"width","type":"dimension","platformNames":["minWidth","maxWidth"]}]}]""",
        )
        val first = importMeta(request).report()
        assertEquals(listOf(1, 2, 2, 3, 0), first.ints(*CREATED))
        assertEquals(1, count("components WHERE name = 'Avatar' AND platform = 'compose'"))
        assertEquals(3, count("property_platform_params WHERE platform = 'compose'"))
        assertEquals(2, count("states WHERE component_id IS NOT NULL"))

        val second = importMeta(request).report()
        assertEquals(listOf(0, 0, 0, 0, 0), second.ints(*CREATED))
        assertEquals(3, count("property_platform_params"))
    }

    @Test
    fun `an applied import repeats its saved report and rejects another body with the same key`() = withService {
        val request = componentsBody("compose", dryRun = false)
        val first = importMeta(request, idempotencyKey = "api-meta-import")
        val replay = importMeta(request, idempotencyKey = "api-meta-import")
        val mismatch = importMeta(
            component("compose", prop("other", "color", """["other"]"""), dryRun = false),
            idempotencyKey = "api-meta-import",
        )

        assertEquals(HttpStatusCode.OK, first.status, first.bodyAsText())
        assertEquals(first.bodyAsText(), replay.bodyAsText())
        assertEquals(HttpStatusCode.Conflict, mismatch.status, mismatch.bodyAsText())
        assertEquals(2, count("properties"))
    }

    @Test
    fun `a dry run reports what an applied import does and stores nothing`() = withService {
        val applied = componentsBody("compose", dryRun = false)
        val dry = importMeta(componentsBody("compose", dryRun = true)).report()
        assertEquals(0, count("components"))
        assertEquals(null, queryNullable("SELECT to_regclass('public.design_system_changes')"))
        val real = importMeta(applied).report()
        assertEquals(dry - "releaseId", real - "releaseId")
    }

    @Test
    fun `unknown type rejects the whole release and a corrected retry can change a projected type`() = withService {
        importMeta(component("compose", prop("fill", "color", """["fill"]"""), dryRun = false)).report()
        val rejected = importMeta(
            component(
                "compose",
                prop("fill", "shape", """["fill","fillAlt"]""") + "," + prop("odd", "gizmo", """["odd"]"""),
                dryRun = false,
            ),
        )
        assertEquals(HttpStatusCode.UnprocessableEntity, rejected.status, rejected.bodyAsText())
        assertEquals(0, count("property_platform_params WHERE name = 'fillAlt'"))
        assertEquals(0, count("properties WHERE name = 'odd'"))
        importMeta(component("compose", prop("fill", "shape", """["fill","fillAlt"]"""), dryRun = false)).report()
        assertEquals("color", query("SELECT type::text FROM properties WHERE name = 'fill'"))
        assertEquals(
            "shape",
            query(
                "SELECT p.type::text FROM core_release_properties p " +
                    "JOIN core_releases c ON c.id = p.release_id " +
                    "WHERE p.name = 'fill' AND c.provenance = 'imported' ORDER BY c.created_at DESC LIMIT 1",
            ),
        )
    }

    @Test
    fun `components of different platforms are independent`() = withService {
        importMeta(component("compose", """{"name":"p","type":"color","platformNames":["p"]}""", dryRun = false))
        val xml = importMeta(component("xml", prop("p", "dimension", """["android:p"]"""), dryRun = false)).report()
        assertEquals(listOf(1, 1), xml.ints("createdComponents", "createdProperties"))
        assertTrue(xml.strings("typeMismatches").isEmpty())
        assertEquals(2, count("components WHERE name = 'A'"))
        assertEquals("color", typeOn("compose"))
        assertEquals("dimension", typeOn("xml"))
    }

    @Test
    fun `repeats of one property are merged and a contradicting type is rejected`() = withService {
        val rejected = importMeta(
            component(
                "compose",
                prop("w", "dimension", """["a"]""") + "," + prop("w", "color", """["c"]"""),
                dryRun = false,
            ),
        )
        assertEquals(HttpStatusCode.UnprocessableEntity, rejected.status, rejected.bodyAsText())
        assertEquals(0, count("properties"))
        val report = importMeta(
            component(
                "compose",
                prop("w", "dimension", """["a"]""") + "," + prop("w", "dimension", """["b"]"""),
                dryRun = false,
            ),
        ).report()
        assertEquals(listOf(1, 2), report.ints("createdProperties", "createdAliases"))
        assertTrue(report.getValue("rejected").jsonArray.isEmpty())
    }

    @Test
    fun `the earlier single platformName field is accepted and platformNames wins`() = withService {
        importMeta(component("compose", """{"name":"legacy","type":"color","platformName":"old"}""", dryRun = false))
        assertEquals(1, count("property_platform_params WHERE name = 'old'"))
        val both = """{"name":"both","type":"color","platformName":"old2","platformNames":["new2"]}"""
        importMeta(component("compose", both, dryRun = false))
        assertEquals(0, count("property_platform_params WHERE name = 'old2'"))
        assertEquals(1, count("property_platform_params WHERE name = 'new2'"))
    }

    @Test
    fun `deprecation of a platform name is set, changed, cleared and left alone by a string`() = withService {
        suspend fun send(names: String) =
            importMeta(component("compose", prop("s", "shape", names), dryRun = false)).report()

        val created = send("""[{"name":"shape","deprecated":{"message":"use X"}}]""")
        assertEquals(listOf(1, 1), created.ints("createdAliases", "deprecatedMarked"))
        assertEquals("use X", query("SELECT deprecated_message FROM property_platform_params WHERE name = 'shape'"))

        val useY = """[{"name":"shape","deprecated":{"message":"use Y"}}]"""
        assertEquals(listOf(0, 1, 0), send(useY).ints(*DEPRECATION))
        assertEquals(listOf(0, 0, 0), send("""["shape"]""").ints(*DEPRECATION))
        assertEquals("true", query("SELECT deprecated::text FROM property_platform_params WHERE name = 'shape'"))
        assertEquals(listOf(0, 0, 0), send(useY).ints(*DEPRECATION))

        assertEquals(listOf(0, 0, 1), send("""[{"name":"shape"}]""").ints(*DEPRECATION))
        assertEquals("false", query("SELECT deprecated::text FROM property_platform_params WHERE name = 'shape'"))
        assertEquals(0, count("property_platform_params WHERE deprecated_message IS NOT NULL"))

        // a deprecation without a message still means "deprecated"
        send("""[{"name":"shape","deprecated":{"message":""}}]""")
        assertEquals("", query("SELECT deprecated_message FROM property_platform_params WHERE name = 'shape'"))
    }

    @Test
    fun `a dry run shows the deprecation but does not change the status`() = withService {
        importMeta(component("compose", """{"name":"s","type":"shape","platformNames":["shape"]}""", dryRun = false))
        val dry = importMeta(
            component(
                "compose",
                prop("s", "shape", """[{"name":"shape","deprecated":{"message":"m"}}]"""),
                dryRun = true,
            ),
        ).report()
        assertEquals(1, dry.ints("deprecatedMarked").single())
        assertEquals("false", query("SELECT deprecated::text FROM property_platform_params WHERE name = 'shape'"))
    }

    @Test
    fun `absent lists what is stored for the platform but missing from the meta`() = withService {
        importMeta(
            body(
                "compose",
                dryRun = false,
                components = """[{"name":"Keep","properties":[${prop("a", "color", """["a"]""")},""" +
                    """${prop("b", "color", """["b"]""")}]},""" +
                    """{"name":"Gone","properties":[${prop("x", "color", """["x"]""")}]}]""",
            ),
        )
        importMeta(component("xml", prop("z", "color", """["z"]"""), dryRun = false, name = "OtherPlatform"))
        val report = importMeta(
            body(
                "compose",
                dryRun = true,
                components = """[{"name":"Keep","properties":[${prop("a", "color", """["a"]""")}]}]""",
            ),
        ).report()
        assertEquals(listOf("Gone", "Keep.b"), report.strings("absent"))
        assertEquals(1, count("properties WHERE name = 'b'"))
    }

    @Test
    fun `an applied import does not write to the design system journal`() = withService {
        importMeta(componentsBody("compose", dryRun = false, source = "C:\\tmp\\dir/uikit-compose-api-meta.json"))
        assertEquals(null, queryNullable("SELECT to_regclass('public.design_system_changes')"))
        assertEquals(0, count("design_system_components"))

        importMeta(componentsBody("compose", dryRun = false))
        assertFalse(importMeta(componentsBody("compose", dryRun = true)).bodyAsText().isEmpty())
    }

    // ── state support (change add-property-state-support) ─────────────────────────────────

    @Test
    fun `interaction states of the meta are added to the common vocabulary once`() = withService {
        val commonBefore = count("states WHERE component_id IS NULL")
        val request = metaWithStates(
            """"interactionStates":["checked","hovered","text-inlined"],""",
            """[{"name":"A","properties":[]}]""",
        )
        val first = importMeta(request).report()
        assertEquals(2, first.ints("createdStates").single())
        assertEquals(commonBefore + 2, count("states WHERE component_id IS NULL"))
        assertEquals(1, count("states WHERE component_id IS NULL AND name = 'checked'"))

        assertEquals(0, importMeta(request).report().ints("createdStates").single())
        importMeta(metaWithStates("", """[{"name":"A","properties":[]}]""")).report()
        assertEquals(commonBefore + 2, count("states WHERE component_id IS NULL"))
    }

    @Test
    fun `state support is written, changed only on difference and unresolved names are reported`() = withService {
        val support = """{"states":["pressed","dragging-over","unknown"],"combinations":true}"""
        val components = """[{"name":"DropZone","states":["dragging-over","disabled"],"properties":[
                {"name":"paddingStart","type":"dimension","platformNames":["paddingStart"],"stateSupport":$support},
                {"name":"orientation","type":"value","platformNames":["orientation"],
                 "stateSupport":{"states":[],"combinations":false}},
                {"name":"legacy","type":"color","platformNames":["legacy"]}]}]"""
        val request = metaWithStates("", components)
        val first = importMeta(request).report()
        assertEquals(0, first.ints("stateSupportChanged").single())
        assertEquals(listOf("DropZone.paddingStart: unknown"), first.strings("unresolvedStates"))
        assertEquals("t", propertyValue("paddingStart", "state_combinations::text").take(1))
        assertEquals(
            "dragging-over:true,pressed:false",
            query(
                "SELECT string_agg(s.name || ':' || (s.component_id IS NOT NULL)::text, ',' ORDER BY s.name) " +
                    "FROM property_supported_states ps JOIN states s ON s.id = ps.state_id " +
                    "JOIN properties p ON p.id = ps.property_id WHERE p.name = 'paddingStart'",
            ),
        )
        assertEquals("f", propertyValue("orientation", "state_combinations::text").take(1))
        assertEquals(null, queryNullable("SELECT state_combinations::text FROM properties WHERE name = 'legacy'"))

        assertEquals(0, importMeta(request).report().ints("stateSupportChanged").single())

        val narrowed =
            metaWithStates("", components.replace(support, """{"states":["pressed"],"combinations":false}"""))
        val dry = importMeta(narrowed.replace(""""dryRun":false""", """"dryRun":true""")).report()
        assertEquals(1, dry.ints("stateSupportChanged").single())
        assertEquals(2, supportedCount("paddingStart"))
        assertEquals(1, importMeta(narrowed).report().ints("stateSupportChanged").single())
        assertEquals(1, supportedCount("paddingStart"))

        // A manifest without the field keeps the stored support.
        importMeta(metaWithStates("", components.replace(""","stateSupport":$support""", ""))).report()
        assertEquals(1, supportedCount("paddingStart"))
        assertEquals(
            "true:2",
            query(
                "SELECT state_combinations::text || ':' || cardinality(supported_state_ids)::text " +
                    "FROM core_release_properties WHERE name = 'paddingStart' AND state_combinations",
            ),
        )
    }

    @Test
    fun `a name shared with a common state resolves to the common one whatever the import order`() = withService {
        val compose = metaWithStates(
            "",
            """[{"name":"CheckBox","states":["checked"],"properties":[
                {"name":"toggleColor","type":"color","platformNames":["toggleColor"],
                 "stateSupport":{"states":["checked","disabled"],"combinations":true}}]}]""",
        )
        importMeta(compose).report()
        importMeta(
            metaWithStates(""""interactionStates":["checked"],""", """[{"name":"Other","properties":[]}]""", "xml"),
        ).report()
        assertEquals(1, count("states WHERE component_id IS NOT NULL AND name = 'checked'"))
        assertEquals(1, count("states WHERE component_id IS NULL AND name = 'checked'"))
        // Новое общее состояние сразу забирает признак у «тени»: бандл «тени» не отдаёт, и список не должен на неё
        // ссылаться до переимпорта Compose.
        assertEquals(
            0,
            count(
                "property_supported_states ps JOIN states s ON s.id = ps.state_id WHERE s.component_id IS NOT NULL " +
                    "AND EXISTS (SELECT 1 FROM states c WHERE c.component_id IS NULL AND c.name = s.name)",
            ),
        )

        assertEquals(0, importMeta(compose).report().ints("stateSupportChanged").single())
        assertEquals(
            "true,true",
            query(
                "SELECT string_agg((s.component_id IS NULL)::text, ',') FROM property_supported_states ps " +
                    "JOIN states s ON s.id = ps.state_id JOIN properties p ON p.id = ps.property_id " +
                    "WHERE p.name = 'toggleColor'",
            ),
        )
    }

    @Test
    fun `a common state created in the catalog takes the state support off its shadows`() = withService {
        importMeta(
            metaWithStates(
                "",
                """[{"name":"Card","states":["collapsed"],"properties":[
                    {"name":"fill","type":"color","platformNames":["fill"],
                     "stateSupport":{"states":["collapsed"],"combinations":false}}]}]""",
            ),
        ).report()
        val created = service.builder.client.post("/api/design-systems/catalog/states") {
            actor(administrator = true)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"collapsed"}""")
        }
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        assertTrue(supportOnCommonOnly("fill"))

        // Переименование общего состояния в имя «тени» тоже переводит список.
        importMeta(
            metaWithStates(
                "",
                """[{"name":"Card","states":["expanded"],"properties":[
                    {"name":"stroke","type":"color","platformNames":["stroke"],
                     "stateSupport":{"states":["expanded"],"combinations":false}}]}]""",
            ),
        ).report()
        val hovered = query("SELECT id FROM states WHERE component_id IS NULL AND name = 'hovered'")
        val renamed = service.builder.client.patch("/api/design-systems/catalog/states/$hovered") {
            actor(administrator = true)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"expanded"}""")
        }
        assertEquals(HttpStatusCode.OK, renamed.status, renamed.bodyAsText())
        assertTrue(supportOnCommonOnly("stroke"))
    }

    private fun supportOnCommonOnly(property: String) = "true" == query(
        "SELECT bool_and(s.component_id IS NULL)::text FROM property_supported_states ps " +
            "JOIN states s ON s.id = ps.state_id JOIN properties p ON p.id = ps.property_id " +
            "WHERE p.name = '$property'",
    )

    @Test
    fun `a malformed state support is rejected`() = withService {
        listOf(
            """{"states":["pressed"]}""",
            """{"states":[""],"combinations":true}""",
            """{"states":"pressed","combinations":true}""",
        ).forEach { support ->
            val request = component(
                "compose",
                """{"name":"x","type":"color","platformNames":["x"],"stateSupport":$support}""",
            )
            assertEquals(HttpStatusCode.BadRequest, importMeta(request).status, support)
        }
        assertEquals(
            HttpStatusCode.BadRequest,
            importMeta(metaWithStates(""""interactionStates":[""],""", """[{"name":"A","properties":[]}]""")).status,
        )
    }

    private fun metaWithStates(extra: String, components: String, platform: String = "compose") =
        body(platform, dryRun = false, components = components, extra = extra)

    private fun supportedCount(property: String) = count(
        "property_supported_states ps JOIN properties p ON p.id = ps.property_id WHERE p.name = '$property'",
    )

    private fun propertyValue(name: String, column: String) =
        query("SELECT $column FROM properties WHERE name = '$name'")

    // ── fixtures ──────────────────────────────────────────────────────────────────────────

    private fun componentsBody(platform: String, dryRun: Boolean, source: String = "meta.json") = component(
        platform,
        prop("shape", "shape", """["shape"]""") + "," + prop("fill", "color", """["fill"]"""),
        dryRun = dryRun,
        source = source,
    )

    private fun component(
        platform: String,
        properties: String,
        dryRun: Boolean = true,
        name: String = "A",
        source: String = "meta.json",
    ) = body(platform, dryRun, """[{"name":"$name","properties":[$properties]}]""", source)

    private fun body(
        platform: String,
        dryRun: Boolean = true,
        components: String = """[{"name":"A","properties":[{"name":"p","type":"color","platformNames":["p"]}]}]""",
        source: String = "meta.json",
        extra: String = "",
    ): String {
        val bytes = (if (platform == "xml") """{"components":$components}""" else components).toByteArray()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val version = MessageDigest.getInstance("SHA-256").digest(bytes + extra.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val encoded = Base64.getEncoder().encodeToString(bytes)
        return """{"platform":"$platform","meta":{"source":${JsonPrimitive(source)}},""" +
            """"dryRun":$dryRun,$extra"components":$components,"sourceMetaBase64":"$encoded","metaSha256":"$hash",""" +
            """"channel":"stable","coreRelease":{"libraryId":"fixture-$platform",""" +
            """"platform":"$platform","version":"$version"}}"""
    }

    private fun prop(name: String, type: String, names: String) =
        """{"name":"$name","type":"$type","platformNames":$names}"""

    private fun typeOn(platform: String) = query(
        "SELECT p.type::text FROM properties p JOIN components c ON c.id = p.component_id " +
            "WHERE c.platform = '$platform'",
    )

    private suspend fun importMeta(
        body: String,
        admin: Boolean = true,
        idempotencyKey: String? = null,
    ) = service.builder.client.post(PATH) {
        actor(administrator = admin)
        idempotencyKey?.let { header("Idempotency-Key", it) }
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private fun HttpRequestBuilder.actor(administrator: Boolean) {
        header("X-Actor-Type", "user")
        header("X-User-Id", if (administrator) "integration-admin" else "integration-user")
        header("X-Project-Id", if (administrator) "global" else "project-a")
        if (!administrator) header("X-Project-Role", "owner")
        header("X-System-Admin", administrator.toString())
    }

    private suspend fun HttpResponse.report(): JsonObject {
        assertEquals(HttpStatusCode.OK, status, bodyAsText())
        return json.parseToJsonElement(bodyAsText()).jsonObject
    }

    private fun JsonObject.ints(vararg names: String) = names.map { getValue(it).jsonPrimitive.int }

    private fun JsonObject.strings(name: String) = (getValue(name) as JsonArray).map { it.jsonPrimitive.content }

    // ── harness ───────────────────────────────────────────────────────────────────────────

    private class Service(val postgres: IsolatedPostgresDatabase, val builder: ApplicationTestBuilder)

    private lateinit var service: Service

    private fun withService(body: suspend ApiMetaImportHttpPostgresIntegrationTest.() -> Unit) {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication {
                application { partialCatalogModule(configuration(postgres)) }
                service = Service(postgres, this)
                kotlinx.coroutines.runBlocking { body() }
            }
        }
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

    private companion object {
        const val PATH = "/api/admin/component-config/import-api-meta"
        val CREATED = arrayOf(
            "createdComponents",
            "createdProperties",
            "createdStates",
            "createdAliases",
            "unchangedProperties",
        )
        val DEPRECATION = arrayOf("deprecatedMarked", "deprecatedMessageChanged", "deprecatedCleared")
    }
}
