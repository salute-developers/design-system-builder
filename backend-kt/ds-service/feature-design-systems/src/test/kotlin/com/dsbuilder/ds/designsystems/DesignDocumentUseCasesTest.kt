package com.dsbuilder.ds.designsystems

import com.dsbuilder.authorization.AuthorizationPolicyLoader
import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.authorization.ProjectActorType
import com.dsbuilder.authorization.ProjectPrincipal
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentMutationRequest
import com.dsbuilder.ds.core.application.IdempotentReplayException
import com.dsbuilder.ds.core.application.IdempotentRequestLookup
import com.dsbuilder.ds.core.application.IdempotentRequestRepository
import com.dsbuilder.ds.core.application.IdempotentResponse
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.domain.ProjectId
import com.dsbuilder.ds.designsystems.application.CreateDesignDocument
import com.dsbuilder.ds.designsystems.application.CreateDesignDocumentUseCase
import com.dsbuilder.ds.designsystems.application.DesignDocumentCreation
import com.dsbuilder.ds.designsystems.application.DesignDocumentRepository
import com.dsbuilder.ds.designsystems.application.SaveDesignDocument
import com.dsbuilder.ds.designsystems.application.SaveDesignDocumentUseCase
import com.dsbuilder.ds.designsystems.domain.DesignDocument
import com.dsbuilder.ds.designsystems.domain.DesignDocumentEditToken
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Проверяет авторизацию до повторов, неизменяемость публикаций и исходные статусы создания. */
class DesignDocumentUseCasesTest {
    @Test
    fun `write-only PAT cannot retrieve existing content or replay responses`() = runBlocking {
        val fixture = Fixture()
        val context = fixture.context(setOf("design-systems:write"))
        fixture.requests.replay = IdempotentResponse(201, "secret")
        assertEquals(DsResult.Failure(DsFailure.Forbidden), fixture.create.execute(context, fixture.command))
        assertEquals(DsResult.Failure(DsFailure.Forbidden), fixture.save.execute(context, fixture.saveCommand))
        assertEquals(0, fixture.requests.lookups)
        assertEquals(0, fixture.repository.calls)
        assertEquals(0, fixture.transactions.calls)
    }

    @Test
    fun `read-only PAT cannot mutate`() = runBlocking {
        val fixture = Fixture()
        val context = fixture.context(setOf("design-systems:read"))
        assertEquals(DsResult.Failure(DsFailure.Forbidden), fixture.create.execute(context, fixture.command))
        assertEquals(DsResult.Failure(DsFailure.Forbidden), fixture.save.execute(context, fixture.saveCommand))
        assertEquals(0, fixture.transactions.calls)
    }

    @Test
    fun `create preserves status of new and already existing document`() = runBlocking {
        for (created in listOf(true, false)) {
            val fixture = Fixture()
            fixture.repository.created = created
            assertIs<DsResult.Success<DesignDocumentCreation>>(
                fixture.create.execute(fixture.context(), fixture.command),
            )
            assertEquals(if (created) 201 else 200, fixture.requests.saved?.status)
            assertEquals("encoded-document", fixture.requests.saved?.body)
        }
    }

    @Test
    fun `authorized replay does not run creation or recheck previous draft`() {
        val fixture = Fixture()
        fixture.requests.replay = IdempotentResponse(201, "original")
        val replay = assertFailsWith<IdempotentReplayException> {
            runBlocking { fixture.create.execute(fixture.context(), fixture.command) }
        }
        assertEquals("original", replay.response.body)
        assertEquals(0, fixture.repository.calls)
    }

    @Test
    fun `creation conflict is not recorded as success`() = runBlocking {
        val fixture = Fixture()
        fixture.repository.failure = DsFailure.Conflict("DRAFT_STALE", draftId = UUID.randomUUID().toString())
        val result = fixture.create.execute(fixture.context(), fixture.command)
        assertEquals(fixture.repository.failure, assertIs<DsResult.Failure>(result).error)
        assertEquals(null, fixture.requests.saved)
    }

    @Test
    fun `published writes fail before entering a mutation transaction`() = runBlocking {
        val fixture = Fixture()
        val context = fixture.context().copy(versionId = UUID.randomUUID())
        assertEquals(
            DsResult.Failure(DsFailure.Conflict("READ_ONLY_VERSION")),
            fixture.save.execute(context, fixture.saveCommand),
        )
        assertEquals(0, fixture.transactions.calls)
    }

    @Test
    fun `save normalizes line endings without trimming input`() = runBlocking {
        val fixture = Fixture()
        fixture.save.execute(fixture.context(), fixture.saveCommand.copy(content = "a  \r\n\r\n"))
        assertEquals("a  \n\n", fixture.repository.lastSave?.content)
        assertEquals(fixture.saveCommand.editToken, fixture.repository.lastSave?.editToken)
    }

    @Test
    fun `oversized input is rejected before repository access`() = runBlocking {
        val fixture = Fixture()
        val result = fixture.save.execute(fixture.context(), fixture.saveCommand.copy(content = "я".repeat(131073)))
        assertEquals(
            "DOCUMENT_TOO_LARGE",
            assertIs<DsFailure.Unprocessable>(assertIs<DsResult.Failure>(result).error).code,
        )
        assertEquals(0, fixture.repository.calls)
        assertTrue(fixture.transactions.calls == 0)
    }
}

private class Fixture {
    val repository = DocumentRepositoryStub()
    val requests = DocumentRequestsStub()
    val transactions = DocumentTransactions()
    private val policy = DsAccessPolicy(PolicyEvaluator(AuthorizationPolicyLoader.loadEmbedded()))
    val create = CreateDesignDocumentUseCase(repository, policy, transactions, requests)
    val save = SaveDesignDocumentUseCase(repository, policy, transactions)
    val command = CreateDesignDocument(UUID.randomUUID(), UUID.randomUUID())
    val saveCommand = SaveDesignDocument(command.designSystemId, "text", repository.document.editToken!!)

    fun context(scopes: Set<String> = setOf("design-systems:read", "design-systems:write")) = DsRequestContext(
        ProjectPrincipal(
            ProjectActorType.PERSONAL_ACCESS_TOKEN,
            "actor",
            "project",
            "maintainer",
            scopes,
            personalAccessTokenId = "pat",
        ),
        "correlation",
        mutationRequest = IdempotentMutationRequest("key", "POST /documents/design", command, 201),
        idempotentResponseEncoder = { "encoded-document" },
    )
}

private class DocumentRepositoryStub : DesignDocumentRepository {
    val document = UUID.randomUUID().let { id ->
        val draft = UUID.randomUUID()
        DesignDocument(id, "text", draft, DesignDocumentEditToken(id, draft, 1), Instant.EPOCH, "actor")
    }
    var calls = 0
    var created = true
    var failure: DsFailure? = null
    var lastSave: SaveDesignDocument? = null
    override suspend fun read(context: DsRequestContext, designSystemId: UUID) = document
    override suspend fun initializeBaseline(designSystemId: UUID, name: String) = Unit
    override suspend fun createFromTemplate(
        context: DsRequestContext,
        command: CreateDesignDocument,
    ): DsResult<DesignDocumentCreation> {
        calls++
        return failure?.let { DsResult.Failure(it) } ?: DsResult.Success(DesignDocumentCreation(document, created))
    }
    override suspend fun save(context: DsRequestContext, command: SaveDesignDocument): DsResult<DesignDocument> {
        calls++
        lastSave = command
        return failure?.let { DsResult.Failure(it) } ?: DsResult.Success(document.copy(content = command.content))
    }
}

private class DocumentRequestsStub : IdempotentRequestRepository {
    var lookups = 0
    var replay: IdempotentResponse? = null
    var saved: IdempotentResponse? = null
    override suspend fun lookup(
        projectId: ProjectId,
        key: String,
        operation: String,
        requestHash: String,
        creationLease: UUID?,
    ): IdempotentRequestLookup {
        lookups++
        return replay?.let { IdempotentRequestLookup.Replayed(it) } ?: IdempotentRequestLookup.New
    }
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

private class DocumentTransactions : TransactionRunner {
    var calls = 0
    override suspend fun <T> required(block: suspend () -> DsResult<T>): DsResult<T> {
        calls++
        return block()
    }
    override suspend fun <T> rollback(context: DsRequestContext, block: suspend () -> DsResult<T>) = required(block)
    override suspend fun <T> readOnly(block: suspend () -> DsResult<T>) = required(block)
}
