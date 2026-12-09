package com.dsbuilder.app.presentation

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.presentation.dsFailureOutcome
import com.dsbuilder.ds.core.presentation.installLegacyValidationError
import com.dsbuilder.ds.core.presentation.respondFailure
import com.dsbuilder.ds.core.presentation.status
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

class DsFailureHttpContractTest {
    private data class Case(
        val failure: DsFailure,
        val status: HttpStatusCode,
        val outcome: String,
        val body: String,
    )

    private val cases = listOf(
        Case(
            DsFailure.Forbidden,
            HttpStatusCode.Forbidden,
            "rbac_denied",
            """{"error":"Forbidden"}""",
        ),
        Case(
            DsFailure.NotFound,
            HttpStatusCode.NotFound,
            "ownership_or_missing",
            """{"error":"Not found"}""",
        ),
        Case(
            DsFailure.DependencyUnavailable("private-dependency-name"),
            HttpStatusCode.ServiceUnavailable,
            "dependency_unavailable",
            """{"error":"Dependency unavailable"}""",
        ),
        Case(
            DsFailure.TechnicalFailure,
            HttpStatusCode.InternalServerError,
            "transaction_failure",
            """{"error":"Internal server error"}""",
        ),
        Case(
            DsFailure.InvalidRequest("invalid_body"),
            HttpStatusCode.BadRequest,
            "invalid_request",
            """{"error":{"formErrors":[],"fieldErrors":{}}}""",
        ),
        Case(
            DsFailure.InvalidRequest("invalid_design_system_id", message = "Invalid UUID"),
            HttpStatusCode.BadRequest,
            "invalid_request",
            """{
                "error":{"formErrors":[],"fieldErrors":{"designSystemId":["Must be a valid UUID"]}},
                "message":"Invalid UUID"
            }""",
        ),
        Case(
            DsFailure.InvalidRequest("INVALID_QUERY", transactionFailure = true),
            HttpStatusCode.BadRequest,
            "transaction_failure",
            """{"error":"INVALID_QUERY","code":"INVALID_QUERY"}""",
        ),
        Case(
            DsFailure.InvalidRequest(
                "invalid_enum_value",
                details = mapOf("property" to "size"),
                listDetails = mapOf("allowed" to listOf("small", "large")),
                message = "Choose an allowed value",
            ),
            HttpStatusCode.BadRequest,
            "invalid_request",
            """{
                "error":"invalid_enum_value",
                "message":"Choose an allowed value",
                "code":"invalid_enum_value",
                "details":{"property":"size","allowed":["small","large"]}
            }""",
        ),
        Case(
            DsFailure.InvalidRequest("unsafe_svg"),
            HttpStatusCode.BadRequest,
            "invalid_request",
            """{"error":"unsafe_svg","code":"unsafe_svg"}""",
        ),
        Case(
            DsFailure.Conflict("draft_changed"),
            HttpStatusCode.Conflict,
            "constraint_conflict",
            """{"error":"draft_changed","code":"draft_changed"}""",
        ),
        Case(
            DsFailure.Conflict("constraint_failure", transactionFailure = true),
            HttpStatusCode.Conflict,
            "transaction_failure",
            """{"error":"constraint_failure","code":"constraint_failure"}""",
        ),
        Case(
            DsFailure.Conflict(
                "revision_conflict",
                editRevision = 3,
                draftId = "current-draft",
                draftRevision = 7L,
                message = "Reload the draft",
                details = mapOf("steps" to listOf(100, 200)),
                blockingCount = 2,
                compatibilityPath = "/api/compatibility",
            ),
            HttpStatusCode.Conflict,
            "constraint_conflict",
            """{
                "error":"revision_conflict",
                "message":"Reload the draft",
                "code":"revision_conflict",
                "editRevision":3,
                "draftId":"current-draft",
                "draftRevision":7,
                "details":{"steps":[100,200]},
                "blockingCount":2,
                "compatibilityPath":"/api/compatibility"
            }""",
        ),
        Case(
            DsFailure.Unprocessable("COMPOSE_SEED_INVALID", "Invalid seed"),
            HttpStatusCode.UnprocessableEntity,
            "unprocessable",
            """{"error":"COMPOSE_SEED_INVALID","message":"Invalid seed"}""",
        ),
        Case(
            DsFailure.Unprocessable(
                "COMPOSE_SEED_CORE_INCOMPATIBLE",
                "Incompatible Core",
                fields = mapOf("version" to "1.0", "channel" to "dev"),
            ),
            HttpStatusCode.UnprocessableEntity,
            "unprocessable",
            """{
                "error":"COMPOSE_SEED_CORE_INCOMPATIBLE",
                "message":"Incompatible Core",
                "code":"COMPOSE_SEED_CORE_INCOMPATIBLE",
                "details":{"version":"1.0","channel":"dev"}
            }""",
        ),
        Case(
            DsFailure.Unprocessable(
                "VARIATION_CORE_PROP_CONFLICT",
                "Incompatible variation",
                fields = mapOf("ignored" to "field"),
                details = Json.parseToJsonElement("""{"coreProp":{"name":"size","values":["small"]}}""")
                    .jsonObject,
            ),
            HttpStatusCode.UnprocessableEntity,
            "unprocessable",
            """{
                "error":"VARIATION_CORE_PROP_CONFLICT",
                "message":"Incompatible variation",
                "code":"VARIATION_CORE_PROP_CONFLICT",
                "details":{"coreProp":{"name":"size","values":["small"]}}
            }""",
        ),
    )

    @Test
    fun `failure status envelope and telemetry retain their public contract`() = testApplication {
        val outcomes = mutableMapOf<Int, String?>()
        application {
            install(ContentNegotiation) { json() }
            routing {
                get("/{case}") {
                    val index = requireNotNull(call.parameters["case"]).toInt()
                    call.respondFailure(cases[index].failure)
                    outcomes[index] = call.dsFailureOutcome()
                }
            }
        }
        cases.forEachIndexed { index, case ->
            assertEquals(case.status, case.failure.status(), "saved operation status for case $index")
            val response = client.get("/$index")
            assertEquals(case.status, response.status, "HTTP status for case $index")
            assertEquals(
                Json.parseToJsonElement(case.body),
                Json.parseToJsonElement(response.bodyAsText()),
                "HTTP body for case $index",
            )
            assertEquals(case.outcome, outcomes[index], "telemetry for case $index")
        }
    }

    @Test
    fun `legacy validation adapter overrides only invalid body`() = testApplication {
        val legacy = Json.parseToJsonElement("""{"formErrors":["Legacy body error"],"fieldErrors":{}}""")
        application {
            install(ContentNegotiation) { json() }
            routing {
                get("/{code}") {
                    call.installLegacyValidationError { legacy }
                    call.respondFailure(DsFailure.InvalidRequest(requireNotNull(call.parameters["code"])))
                }
            }
        }
        assertEquals(
            Json.parseToJsonElement("""{"error":$legacy}"""),
            Json.parseToJsonElement(client.get("/invalid_body").bodyAsText()),
        )
        assertEquals(
            Json.parseToJsonElement("""{"error":"INVALID_QUERY","code":"INVALID_QUERY"}"""),
            Json.parseToJsonElement(client.get("/INVALID_QUERY").bodyAsText()),
        )
        assertEquals(
            Json.parseToJsonElement(
                """{"error":{"formErrors":[],"fieldErrors":{"id":["Must be a valid UUID"]}}}""",
            ),
            Json.parseToJsonElement(client.get("/invalid_id").bodyAsText()),
        )
    }
}
