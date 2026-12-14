package com.dsbuilder.ds.designsystems

import com.dsbuilder.authorization.AuthorizationPolicyLoader
import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentReplayException
import com.dsbuilder.ds.core.application.IdempotentRequestLookup
import com.dsbuilder.ds.core.application.IdempotentRequestRepository
import com.dsbuilder.ds.core.application.IdempotentResponse
import com.dsbuilder.ds.core.application.PublicationTransactionRunner
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.application.valueOr
import com.dsbuilder.ds.core.domain.ProjectId
import com.dsbuilder.ds.core.presentation.configureDsServiceEntry
import com.dsbuilder.ds.core.presentation.respondIdempotentReplay
import com.dsbuilder.ds.designsystems.application.CreateDesignSystemVersion
import com.dsbuilder.ds.designsystems.application.CreateDesignSystemVersionUseCase
import com.dsbuilder.ds.designsystems.application.DesignSystemPublicationSync
import com.dsbuilder.ds.designsystems.application.DesignSystemVersionRepository
import com.dsbuilder.ds.designsystems.application.GetDesignSystemVersionUseCase
import com.dsbuilder.ds.designsystems.application.ListVersionsByDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.PublishDesignSystemResult
import com.dsbuilder.ds.designsystems.data.HttpDesignSystemPublicationSync
import com.dsbuilder.ds.designsystems.di.designSystemPublicationSyncModule
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import com.dsbuilder.ds.designsystems.domain.DesignSystemVersion
import com.dsbuilder.ds.designsystems.domain.DesignSystemVersionId
import com.dsbuilder.ds.designsystems.presentation.CreateDesignSystemVersionRequest
import com.dsbuilder.ds.designsystems.presentation.DesignSystemVersionResponse
import com.dsbuilder.ds.designsystems.presentation.designSystemVersionRoutes
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.plugins.statuspages.exception
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.ByteChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.koin.dsl.koinApplication
import java.io.IOException
import java.net.URI
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DesignSystemPublicationSyncTest {
    @Test
    fun `new publication sends one request after commit and replay uses stored response`() = verifyGateway(
        handler = { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("$GATEWAY/api/internal/ds-builder/sync", request.url.toString())
            assertEquals("Bearer $TOKEN", request.headers[HttpHeaders.Authorization])
            val body = assertIs<TextContent>(request.body)
            assertEquals(ContentType.Application.Json, body.contentType)
            val expected = """{"systems":[{"projectId":"$PROJECT","systemId":"${SYSTEM.value}"}]}"""
            assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(body.text))
            respond("", HttpStatusCode.NoContent)
        },
        publish = {
            val created = assertCreated()
            assertEquals(created, assertCreated())
        },
    )

    @Test
    fun `successful gateway response does not wait for its body`() = verifyGateway(
        handler = {
            val response = respond(ByteChannel(), HttpStatusCode.OK)
            CoroutineScope(response.callContext).launch { awaitCancellation() }
            response
        },
        publish = {
            withTimeout(1_500) { assertCreated() }
        },
    )

    @Test
    fun `gateway server error preserves publication`() = verifyGateway(
        handler = { respond("unavailable", HttpStatusCode.ServiceUnavailable) },
    )

    @Test
    fun `gateway redirect preserves publication and is not followed`() = verifyGateway(
        handler = {
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://redirect.example.test"))
        },
    )

    @Test
    fun `gateway transport error preserves publication`() = verifyGateway(
        handler = { throw IOException("test connection failure") },
    )

    @Test
    fun `gateway timeout preserves publication`() = verifyGateway(handler = { awaitCancellation() })

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `gateway timeout is capped at two seconds`() = runTest {
        var requestStarted = false
        val engineConfig = MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                requestStarted = true
                awaitCancellation()
            }
        }
        MockEngine(engineConfig).use { engine ->
            HttpDesignSystemPublicationSync(URI.create(GATEWAY), TOKEN, engine).use { sync ->
                sync.notifyPublished(ProjectId(PROJECT), SYSTEM)
            }
        }
        assertTrue(requestStarted)
        assertEquals(2_000L, currentTime)
    }

    @Test
    fun `conflicted publication skips sync`() = testApplication {
        configurePublication(unexpectedSync, outcome = PublishDesignSystemResult.EmptyDraft)
        assertEquals(HttpStatusCode.Conflict, publish().status)
    }

    @Test
    fun `rolled back publication skips sync`() = testApplication {
        configurePublication(unexpectedSync, transactions = TestPublicationTransactions(rollback = true))
        assertEquals(HttpStatusCode.InternalServerError, publish().status)
    }

    @Test
    fun `incomplete configuration skips sync and preserves publication`() {
        listOf(null to TOKEN, URI.create(GATEWAY) to " ").forEach { (gateway, token) ->
            val dependencies = koinApplication { modules(designSystemPublicationSyncModule(gateway, token)) }
            try {
                val sync = dependencies.koin.get<DesignSystemPublicationSync>()
                assertFalse(sync is HttpDesignSystemPublicationSync)
                testApplication {
                    configurePublication(sync)
                    assertCreated()
                }
            } finally {
                dependencies.close()
            }
        }
    }

    private fun verifyGateway(
        handler: MockRequestHandler,
        publish: suspend ApplicationTestBuilder.() -> Unit = { assertCreated() },
    ) {
        val transactions = TestPublicationTransactions()
        val calls = AtomicInteger()
        MockEngine { request ->
            assertTrue(transactions.committed, "Sync must start after the publication transaction has returned")
            calls.incrementAndGet()
            handler(request)
        }.use { engine ->
            HttpDesignSystemPublicationSync(URI.create("$GATEWAY/"), TOKEN, engine).use { sync ->
                testApplication {
                    configurePublication(sync, transactions)
                    publish()
                }
            }
        }
        assertEquals(1, calls.get())
    }

    private fun ApplicationTestBuilder.configurePublication(
        sync: DesignSystemPublicationSync,
        transactions: TestPublicationTransactions = TestPublicationTransactions(),
        outcome: PublishDesignSystemResult = PublishDesignSystemResult.Published(VERSION),
    ) {
        val evaluator = PolicyEvaluator(AuthorizationPolicyLoader.loadEmbedded())
        val policy = DsAccessPolicy(evaluator)
        val repository = TestVersions(outcome)
        val useCase = CreateDesignSystemVersionUseCase(policy, transactions, repository, TestIdempotentRequests(), sync)
        application {
            configureDsServiceEntry(this)
            install(ContentNegotiation) { json() }
            install(StatusPages) {
                exception<IdempotentReplayException> { call, error -> call.respondIdempotentReplay(error.response) }
            }
            routing {
                designSystemVersionRoutes(
                    evaluator,
                    GetDesignSystemVersionUseCase(policy, transactions, repository),
                    ListVersionsByDesignSystemUseCase(policy, transactions, repository),
                    useCase,
                    Json,
                )
            }
        }
    }

    private suspend fun ApplicationTestBuilder.assertCreated(): DesignSystemVersionResponse = withTimeout(10_000) {
        val response = publish()
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        val version = Json.decodeFromString<DesignSystemVersionResponse>(response.bodyAsText())
        assertEquals(DesignSystemVersionResponse.from(VERSION), version)
        version
    }

    private suspend fun ApplicationTestBuilder.publish() = client.post("/api/design-systems/${SYSTEM.value}/versions") {
        header("X-Actor-Type", "user")
        header("X-User-Id", "publisher")
        header("X-Project-Id", PROJECT)
        header("X-Project-Role", "owner")
        header("Idempotency-Key", "publish-once")
        contentType(ContentType.Application.Json)
        setBody(
            Json.encodeToString(CreateDesignSystemVersionRequest(VERSION.id.value.toString(), 1, "1.0.0", "Initial")),
        )
    }

    private companion object {
        const val GATEWAY = "https://sync.example.test"
        const val TOKEN = "test-token"
        const val PROJECT = "project-42"
        val SYSTEM = DesignSystemId(UUID.randomUUID())
        val VERSION = DesignSystemVersion(
            DesignSystemVersionId(UUID.randomUUID()),
            SYSTEM,
            1,
            1,
            "1.0.0",
            "Initial",
            Instant.EPOCH,
        )
        val unexpectedSync = DesignSystemPublicationSync { _, _ -> error("Unexpected sync") }
    }
}

private class TestPublicationTransactions(private val rollback: Boolean = false) :
    PublicationTransactionRunner,
    TransactionRunner {
    @Volatile
    var committed = false
        private set

    override suspend fun <T> required(
        context: DsRequestContext,
        designSystemId: UUID,
        beforeLock: suspend () -> DsResult<Unit>,
        block: suspend () -> DsResult<T>,
    ): DsResult<T> {
        beforeLock().valueOr { return it }
        return required(context, designSystemId, block)
    }

    override suspend fun <T> required(
        context: DsRequestContext,
        designSystemId: UUID,
        block: suspend () -> DsResult<T>,
    ): DsResult<T> {
        val result = block()
        if (rollback) return DsResult.Failure(DsFailure.TechnicalFailure)
        committed = result is DsResult.Success
        return result
    }

    override suspend fun <T> required(block: suspend () -> DsResult<T>) = block()
    override suspend fun <T> readOnly(block: suspend () -> DsResult<T>) = block()

    override suspend fun <T> rollback(
        context: DsRequestContext,
        block: suspend () -> DsResult<T>,
    ): DsResult<T> = error("Unexpected rollback")
}

private class TestVersions(private val outcome: PublishDesignSystemResult) : DesignSystemVersionRepository {
    override suspend fun publish(projectId: ProjectId, command: CreateDesignSystemVersion) = outcome
    override suspend fun list(projectId: ProjectId): List<DesignSystemVersion> = error("Unexpected list")
    override suspend fun find(
        projectId: ProjectId,
        id: DesignSystemVersionId,
    ): DesignSystemVersion = error("Unexpected find")
    override suspend fun listByDesignSystem(
        projectId: ProjectId,
        designSystemId: DesignSystemId,
    ): List<DesignSystemVersion> =
        error("Unexpected listByDesignSystem")
}

private class TestIdempotentRequests : IdempotentRequestRepository {
    private var saved: IdempotentResponse? = null

    override suspend fun lookup(
        projectId: ProjectId,
        key: String,
        operation: String,
        requestHash: String,
        creationLease: UUID?,
    ) = saved?.let(IdempotentRequestLookup::Replayed) ?: IdempotentRequestLookup.New

    override suspend fun save(
        projectId: ProjectId,
        key: String,
        actorId: String,
        operation: String,
        requestHash: String,
        response: IdempotentResponse,
    ) {
        saved = response
    }
}
