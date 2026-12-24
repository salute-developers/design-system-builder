package com.dsbuilder.frontend.mcpserver

import com.dsbuilder.frontend.feature.components.application.ComponentReadUseCases
import com.dsbuilder.frontend.feature.components.application.EditComponentUseCase
import com.dsbuilder.frontend.feature.components.application.SearchIconsUseCase
import com.dsbuilder.frontend.feature.docs.application.DocsReadUseCases
import com.dsbuilder.frontend.feature.ds.application.DiscoverDesignSystemVersionsUseCase
import com.dsbuilder.frontend.feature.ds.application.ListDesignSystemsUseCase
import com.dsbuilder.frontend.feature.ds.application.ReadDesignSystemModelUseCase
import com.dsbuilder.frontend.feature.projects.application.ListProjectsUseCase
import com.dsbuilder.frontend.feature.status.application.CheckProjectStatusCommand
import com.dsbuilder.frontend.feature.status.application.CheckProjectStatusErrorCode
import com.dsbuilder.frontend.feature.status.application.CheckProjectStatusResult
import com.dsbuilder.frontend.feature.status.application.CheckProjectStatusUseCase
import com.dsbuilder.frontend.feature.theme.application.EditThemeUseCase
import com.dsbuilder.frontend.feature.theme.application.EditTokenUseCase
import com.dsbuilder.frontend.feature.theme.application.ReadTokenEditDataUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.io.Sink
import kotlinx.io.Source
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Semantic version reported by both MCP launchers.
 */
public const val MCP_SERVER_VERSION: String = "0.2.0"

/**
 * Runtime inputs shared by the CLI and Node MCP launchers.
 */
public data class McpServerConfig(
    /** Optional backend API URL supplied by launcher arguments. */
    public val apiUrlOverride: String? = null,
    /** Optional starting directory for common project context resolution. */
    public val workspace: String? = null,
    /** Команда входа текущего launcher для нейтральных подсказок. */
    public val authLoginCommand: String = "dsbuilder auth login",
    /** Restrict this connection to read tools and expose the MCP Apps views. */
    public val readOnlyApps: Boolean = false,
)

/**
 * Adapter used by MCP handlers to read project status without depending on CLI presentation.
 */
public fun interface McpProjectStatusReader {
    /**
     * Reads backend project status with the shared credential and API URL semantics.
     */
    public suspend fun read(
        apiKeyOverride: String?,
        apiUrlOverride: String?,
        workspace: String?,
    ): CheckProjectStatusResult

    /** Reads status for one explicit design-system selection. */
    public suspend fun read(
        apiKeyOverride: String?,
        apiUrlOverride: String?,
        workspace: String?,
        designSystemUri: String?,
    ): CheckProjectStatusResult = read(apiKeyOverride, apiUrlOverride, workspace)
}

/**
 * MCP status reader backed by the existing status use case.
 */
public class CheckProjectStatusMcpReader(
    private val useCase: CheckProjectStatusUseCase,
) : McpProjectStatusReader {
    override suspend fun read(
        apiKeyOverride: String?,
        apiUrlOverride: String?,
        workspace: String?,
    ): CheckProjectStatusResult =
        useCase.execute(CheckProjectStatusCommand(apiKeyOverride, apiUrlOverride, workspace))

    override suspend fun read(
        apiKeyOverride: String?,
        apiUrlOverride: String?,
        workspace: String?,
        designSystemUri: String?,
    ): CheckProjectStatusResult =
        useCase.execute(CheckProjectStatusCommand(apiKeyOverride, apiUrlOverride, workspace, designSystemUri))
}

/**
 * JSON-compatible MCP tool metadata used by contract tests and launchers.
 */
@Serializable
public data class McpToolDefinition(
    /** Stable MCP tool name. */
    public val name: String,
    /** Human-readable tool description. */
    public val description: String,
    /** Serializable input property definitions forwarded to the MCP JSON Schema. */
    public val inputSchema: Map<String, McpToolInputDefinition> = emptyMap(),
    /** Инструмент только читает данные. */
    public val readOnly: Boolean = true,
    /** Операция может удалять данные. */
    public val destructive: Boolean = false,
)

/**
 * One MCP tool input property before conversion to the SDK-specific JSON Schema type.
 */
@Serializable
public data class McpToolInputDefinition(
    /** Тип JSON Schema. Значение json обозначает исходное JSON-значение с проверкой на backend. */
    public val type: String = "string",
    /** Agent-facing parameter semantics and usage guidance. */
    public val description: String? = null,
    /** Optional closed set of accepted string values. */
    public val allowedValues: List<String> = emptyList(),
    /** JSON Schema item type when [type] is `array`. */
    public val itemType: String? = null,
    /** Required input for the tool schema. */
    public val required: Boolean = false,
    /** Поля вложенного объекта. */
    public val properties: Map<String, McpToolInputDefinition> = emptyMap(),
    /** Схема элемента массива, включая вложенные объекты. */
    public val items: McpToolInputDefinition? = null,
    /** Разрешено явное JSON null. */
    public val nullable: Boolean = false,

)

/**
 * Stable tool handler result before conversion to SDK-specific result types.
 */
@Serializable
public data class McpToolResult(
    /** Whether the tool result represents a domain/tool error. */
    public val isError: Boolean,
    /** Serialized JSON payload returned to the MCP client. */
    public val body: String,
    /** View data matching the advertised output schema on an Apps connection. */
    public val structuredContent: JsonObject? = null,
)

/**
 * Stable structured error payload for backend and context failures.
 */
@Serializable
public data class McpToolError(
    /** Stable machine-readable error code. */
    public val code: String,
    /** Sanitized user-facing error message. */
    public val message: String,
    /** Optional sanitized structured details. */
    public val details: Map<String, String> = emptyMap(),
)

@Serializable
private data class StatusBody(
    val projectName: String,
    val designSystemName: String,
    val configPath: String,
    val apiUrl: String,
    val accessMode: String = "project",
    val version: String? = null,
)

/**
 * Shared MCP tool registry and handlers. Transport-specific launchers adapt this to stdio.
 */
public class DsBuilderMcpServerCore(
    private val config: McpServerConfig,
    private val projectStatusReader: McpProjectStatusReader,
    private val docsReadUseCases: DocsReadUseCases? = null,
    private val componentReadUseCases: ComponentReadUseCases? = null,
    private val modelReadUseCase: ReadDesignSystemModelUseCase? = null,
    private val json: Json = Json { encodeDefaults = true },
    private val listProjectsUseCase: ListProjectsUseCase? = null,
    private val listDesignSystemsUseCase: ListDesignSystemsUseCase? = null,
    private val discoverVersionsUseCase: DiscoverDesignSystemVersionsUseCase? = null,
    private val toolObserver: suspend (String, String) -> Unit = { _, _ -> },
    private val editTokenUseCase: EditTokenUseCase? = null,
    private val editThemeUseCase: EditThemeUseCase? = null,
    private val readTokenEditDataUseCase: ReadTokenEditDataUseCase? = null,
    private val editComponentUseCase: EditComponentUseCase? = null,
    private val designDocumentUseCases: com.dsbuilder.frontend.feature.docs.application.DesignDocumentUseCases? = null,
    searchIconsUseCase: SearchIconsUseCase? = null,
) {
    private val toolOutcomes = mapOf(false to "success", true to "failure")
    private val readContext = McpReadToolContext(config, json)
    private val editorTools = McpEditorTools(
        editTokenUseCase,
        editThemeUseCase,
        readTokenEditDataUseCase,
        editComponentUseCase,
        readContext,
    )
    private val designDocuments = DesignDocumentMcpTools(designDocumentUseCases, readContext)
    private val documentNames = designDocumentMcpDefinitions().map { it.name }.toSet()
    private val editorNames = editorMcpToolDefinitions().map { it.name }.toSet()
    private val documentationMcpTools = DocumentationMcpTools(docsReadUseCases, readContext)
    private val codeBindingMcpTools = CodeBindingMcpTools(docsReadUseCases, readContext)
    private val componentMcpTools = ComponentMcpTools(componentReadUseCases, readContext)
    private val modelMcpTools = ModelMcpTools(
        modelReadUseCase,
        readContext,
        discoverVersionsUseCase,
        config.apiUrlOverride,
    )
    private val discovery = DiscoveryMcpTools(
        listProjectsUseCase,
        listDesignSystemsUseCase,
        readContext,
        config.apiUrlOverride,
    )
    private val nonModelHandlers: Map<String, suspend (JsonObject) -> McpToolResult> = mapOf(
        iconSearchTool.name to IconSearchMcpTool(searchIconsUseCase, readContext)::search,
        "projects_list" to discovery::projects,
        "design_systems_list" to discovery::systems,
        "project_get_status" to ::projectGetStatus,
        "documentation_search" to documentationMcpTools::documentationSearch,
        "documentation_publications_list" to documentationMcpTools::publicationsList,
        "documentation_fetch" to documentationMcpTools::documentationFetch,
        "documentation_get_navigation" to documentationMcpTools::documentationNavigation,
        "documentation_get_page" to documentationMcpTools::documentationPage,
        "code_binding_search" to codeBindingMcpTools::codeBindingSearch,
        "code_binding_get" to codeBindingMcpTools::codeBindingGet,
        "component_config_get" to componentMcpTools::componentConfigGet,
        "component_configurations_list" to componentMcpTools::configurationsList,
        "component_tokens_get" to componentMcpTools::componentTokensGet,
    )

    internal val readOnlyApps: Boolean get() = config.readOnlyApps

    private val registeredTools = if (config.readOnlyApps) {
        readOnlyMcpToolDefinitions().filter { it.name in appReadTools }.map(::withAppInputs)
    } else {
        readOnlyMcpToolDefinitions() + editorMcpToolDefinitions() + designDocumentMcpDefinitions()
    }

    /** Tools registered for this connection. */
    public fun tools(): List<McpToolDefinition> = registeredTools

    /**
     * Dispatches one MCP tool call to the shared application layer.
     */
    public suspend fun callTool(name: String, arguments: JsonObject = JsonObject(emptyMap())): McpToolResult {
        if (tools().none { it.name == name }) return protocolError("Unknown tool: $name")
        var outcome = "failure"
        try {
            val result = if (name in documentNames) {
                designDocuments.call(name, arguments)
            } else if (name in editorNames) {
                editorTools.call(name, arguments)
            } else if (readOnlyApps && name in appViews) {
                callAppView(name, arguments, ::readTool)
            } else {
                readTool(name, arguments)
            }
            outcome = toolOutcomes.getValue(result.isError)
            return result
        } catch (cancelled: CancellationException) {
            outcome = "cancelled"
            throw cancelled
        } finally {
            notifyToolObserver(name, outcome)
        }
    }

    private suspend fun readTool(name: String, arguments: JsonObject): McpToolResult =
        nonModelHandlers[name]?.invoke(arguments) ?: modelMcpTools.read(name, arguments)

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun notifyToolObserver(name: String, outcome: String) {
        try { toolObserver(name, outcome) } catch (
            cancelled: CancellationException,
        ) { throw cancelled } catch (_: Exception) { /* Наблюдение не меняет MCP-ответ. */ }
    }

    private suspend fun projectGetStatus(arguments: JsonObject): McpToolResult =
        when (
            val result = projectStatusReader.read(
                null,
                config.apiUrlOverride,
                config.workspace,
                arguments.optional("designSystem"),
            )
        ) {
            is CheckProjectStatusResult.Authorized -> success(
                StatusBody(
                    projectName = result.projectName,
                    designSystemName = result.designSystemName,
                    configPath = result.configPath,
                    apiUrl = result.apiUrl,
                    accessMode = result.accessMode,
                    version = result.version,
                ),
            )
            is CheckProjectStatusResult.Failed -> toolError(result.code.toMcpErrorCode(), result.message)
        }

    private fun success(body: StatusBody): McpToolResult =
        McpToolResult(isError = false, body = json.encodeToString(StatusBody.serializer(), body))

    private fun toolError(code: String, message: String): McpToolResult =
        McpToolResult(
            isError = true,
            body = json.encodeToString(
                McpToolError(code, message.replace("dsbuilder auth login", config.authLoginCommand)),
            ),
        )

    private fun protocolError(message: String): McpToolResult =
        McpToolResult(isError = true, body = json.encodeToString(McpToolError("PROTOCOL_ERROR", message)))

    private fun CheckProjectStatusErrorCode.toMcpErrorCode(): String = name

    private fun JsonObject.required(name: String): String? = optional(name)?.takeIf(String::isNotBlank)

    private fun JsonObject.optional(name: String, default: String? = null): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) ?: default
}

/**
 * Serves MCP over the platform standard input and output streams.
 */
public expect suspend fun DsBuilderMcpServerCore.serveStandardIo(onError: (Throwable) -> Unit = {})

internal expect fun standardInputSource(): Source

internal expect fun standardOutputSink(): Sink

internal expect fun installProcessShutdownHandler(onShutdown: () -> Unit): ProcessShutdownRegistration

internal interface ProcessShutdownRegistration {
    fun close()
}
