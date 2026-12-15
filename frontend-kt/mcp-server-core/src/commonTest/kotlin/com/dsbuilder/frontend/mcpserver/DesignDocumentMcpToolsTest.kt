package com.dsbuilder.frontend.mcpserver

import com.dsbuilder.frontend.core.application.ContextResolver
import com.dsbuilder.frontend.core.application.ContextSource
import com.dsbuilder.frontend.core.application.ContextSourceResult
import com.dsbuilder.frontend.core.application.CredentialProvider
import com.dsbuilder.frontend.core.application.CredentialResult
import com.dsbuilder.frontend.core.auth.BackendCredential
import com.dsbuilder.frontend.core.auth.BackendCredentialType
import com.dsbuilder.frontend.core.auth.EnvironmentReader
import com.dsbuilder.frontend.core.domain.CredentialEnvName
import com.dsbuilder.frontend.core.domain.DesignSystemId
import com.dsbuilder.frontend.core.domain.ProjectApiUrl
import com.dsbuilder.frontend.core.domain.ProjectContext
import com.dsbuilder.frontend.core.domain.ProjectId
import com.dsbuilder.frontend.core.network.ApiUrlResolver
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClient
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.feature.docs.application.DesignDocumentUseCases
import com.dsbuilder.frontend.feature.docs.docsApplicationModule
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Оба приложения используют одну регистрацию и закрытые схемы документа. */
class DesignDocumentMcpToolsTest {
    @Test
    fun schemasAreClosedAndRequireTheConditionalWriteFields() {
        val tools = designDocumentMcpDefinitions()
        assertEquals(
            setOf("design_document_get", "design_document_create", "design_document_update"),
            tools.map { it.name }.toSet(),
        )
        assertEquals(2, tools.count { !it.readOnly })
        for (tool in tools) {
            val schema = inputObjectSchema(tool.inputSchema)
            assertFalse(schema.getValue("additionalProperties").jsonPrimitive.content.toBoolean())
        }
        val update = tools.single { it.name == "design_document_update" }
        assertTrue(update.inputSchema.getValue("editToken").required)
        assertTrue(update.inputSchema.getValue("idempotencyKey").required)
        assertTrue(update.inputSchema.getValue("content").required)
        assertNotNull(inputObjectError(buildJsonObject { put("force", true) }, update.inputSchema))
    }

    @Test
    fun invalidWritesAreRejectedBeforeRuntimeAccessAndEmptyContentIsAllowed() = runTest {
        val tools = DesignDocumentMcpTools(null, McpReadToolContext(McpServerConfig(), Json))
        val missing = tools.call("design_document_update", JsonObject(emptyMap()))
        assertTrue(missing.isError)
        val emptyContent = tools.call(
            "design_document_update",
            buildJsonObject {
                put("content", "")
                put("editToken", "token")
                put("idempotencyKey", "key")
            },
        )
        val result = Json.parseToJsonElement(emptyContent.body).jsonObject
        assertEquals("BACKEND_UNAVAILABLE", result.getValue("code").jsonPrimitive.content)
    }

    @Test
    fun explicitPublicationWritesKeepTheReadOnlyVersionCode() = runTest {
        val feature = documentFeature()
        val tools = DesignDocumentMcpTools(feature, McpReadToolContext(McpServerConfig(), Json))
        for (name in listOf("design_document_create", "design_document_update")) {
            val response = tools.call(
                name,
                buildJsonObject {
                    put("version", "1.0.0")
                    put("idempotencyKey", "key")
                    if (name == "design_document_create") {
                        put("expectedDraftId", "00000000-0000-0000-0000-000000000001")
                    } else {
                        put("content", "text")
                        put("editToken", "token")
                    }
                },
            )
            assertTrue(response.isError)
            assertEquals(
                "READ_ONLY_VERSION",
                Json.parseToJsonElement(response.body).jsonObject
                    .getValue("code").jsonPrimitive.content,
            )
        }
    }
}

private fun documentFeature(): DesignDocumentUseCases {
    val dependencies = module {
        single {
            ContextResolver(
                listOf(
                    ContextSource {
                        ContextSourceResult.Found(
                            ProjectContext(
                                ProjectId("project"),
                                DesignSystemId("system"),
                                CredentialEnvName("KEY"),
                                "/workspace/.sdds/config.json",
                            ),
                        )
                    },
                ),
            )
        }
        single { ApiUrlResolver(EnvironmentReader { null }) }
        single<CredentialProvider> {
            object : CredentialProvider {
                override suspend fun resolve(
                    apiUrl: ProjectApiUrl,
                    projectKeyOverride: String?,
                    credentialEnvName: CredentialEnvName,
                ) = CredentialResult.Selected(
                    BackendCredential.PersonalAccessToken("test-key"),
                    BackendCredentialType.PERSONAL_ACCESS_TOKEN,
                )
            }
        }
        single<AuthenticatedHttpClientFactory> {
            object : AuthenticatedHttpClientFactory {
                override fun create(
                    apiUrl: String,
                    apiKey: String,
                ): AuthenticatedHttpClient = error("must not call HTTP")
            }
        }
    }
    return koinApplication { modules(docsApplicationModule(), dependencies) }.koin.get()
}
