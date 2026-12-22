@file:Suppress("UnstableApiUsage", "DSL_SCOPE_VIOLATION")

import java.nio.file.Files
import java.util.concurrent.TimeUnit

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("convention.detekt")
    id("convention.spotless")
}

kotlin {
    js(IR) {
        nodejs()
        binaries.executable()
        useCommonJs()
    }

    sourceSets {
        commonMain.dependencies {
            implementation(projects.runtimeNode)
            implementation(projects.coreApplication)
            implementation(projects.coreAuth)
            implementation(projects.coreNetwork)
            implementation(projects.coreWorkspace)
            implementation(projects.featureAuth)
            implementation(projects.featureTheme)
            implementation(projects.featureComponents)
            implementation(projects.featureDs)
            implementation(projects.featureProjects)
            implementation(projects.featureDocs)
            implementation(projects.featureStatus)
            implementation(projects.mcpServerCore)
            implementation(libs.koin.core)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.js)
            implementation(libs.okio)
        }
        jsTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

val npmPackageDir = layout.buildDirectory.dir("npm-package")
val productionKotlinDir = layout.buildDirectory.dir("compileSync/js/main/productionExecutable/kotlin")

tasks.register<Sync>("packageMcpNodeNpm") {
    group = "distribution"
    description = "Assembles the dsbuilder-mcp npm package."

    dependsOn("jsProductionExecutableCompileSync", "jsPackageJson")
    inputs.file(rootProject.layout.buildDirectory.file("js/packages/design-system-builder-frontend-mcp-node/package.json"))

    into(npmPackageDir)

    from(productionKotlinDir) {
        into("dist/kotlin")
    }
    from(layout.projectDirectory.file("README.md"))
    from(layout.projectDirectory.file("LICENSE"))

    doLast {
        val packageDir = npmPackageDir.get().asFile
        val binDir = packageDir.resolve("bin")
        binDir.mkdirs()
        binDir.resolve("dsbuilder-mcp.js").writeText(
            """
            #!/usr/bin/env node
            require('../dist/kotlin/design-system-builder-frontend-mcp-node.js');
            """.trimIndent() + "\n",
        )
        binDir.resolve("dsbuilder-mcp.js").setExecutable(true)
        val runtimeManifest = groovy.json.JsonSlurper().parse(
            rootProject.layout.buildDirectory.file("js/packages/design-system-builder-frontend-mcp-node/package.json").get().asFile,
        ) as Map<*, *>
        val runtimeDependencies = groovy.json.JsonOutput.toJson(runtimeManifest["dependencies"] ?: emptyMap<String, String>())
        packageDir.resolve("package.json").writeText(
            """
            {
              "name": "@dsbuilder/mcp",
              "version": "0.2.0",
              "private": true,
              "dependencies": $runtimeDependencies,
              "license": "UNLICENSED",
              "type": "commonjs",
              "bin": {
                "dsbuilder-mcp": "bin/dsbuilder-mcp.js"
              },
              "files": [
                "bin",
                "dist",
                "README.md",
                "LICENSE"
              ]
            }
            """.trimIndent() + "\n",
        )
    }
}

tasks.register("npmPackMcpNodeSmoke") {
    group = "verification"
    description = "Packs and installs dsbuilder-mcp in a temp directory outside the Gradle build directory."

    dependsOn("packageMcpNodeNpm")

    doLast {
        val smokeDir = Files.createTempDirectory("dsbuilder-mcp-smoke").toFile()
        val homeDir = smokeDir.resolve("home").also { it.mkdirs() }
        val packageDir = npmPackageDir.get().asFile
        fun runChecked(vararg command: String, expectedExitCode: Int = 0): String {
            val builder = ProcessBuilder(*command)
                .directory(smokeDir)
                .redirectErrorStream(true)
            builder.environment()["HOME"] = homeDir.absolutePath
            builder.environment()["DSBUILDER_API_URL"] = "http://localhost:9"
            val process = builder.start()
            val output = process.inputStream.readBytes().decodeToString()
            check(process.waitFor(60, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                "Command timed out: ${command.joinToString(" ")}"
            }
            check(process.exitValue() == expectedExitCode) {
                "Command failed: ${command.joinToString(" ")}\n$output"
            }
            return output
        }
        runChecked("npm", "pack", packageDir.absolutePath)
        val tarball = smokeDir.listFiles()
            ?.single { it.name.endsWith(".tgz") }
            ?: error("npm pack did not produce a tarball.")
        runChecked("npm", "install", "--no-audit", "--ignore-scripts", tarball.absolutePath)
        runChecked(smokeDir.resolve("node_modules/.bin/dsbuilder-mcp").absolutePath, "--help")
        runChecked(smokeDir.resolve("node_modules/.bin/dsbuilder-mcp").absolutePath, "auth", "--help")
        runChecked(smokeDir.resolve("node_modules/.bin/dsbuilder-mcp").absolutePath, "serve", "--help")
        val passwordOutput = runChecked(
            smokeDir.resolve("node_modules/.bin/dsbuilder-mcp").absolutePath,
            "auth",
            "login",
            "--username",
            "alice",
            "--password",
            "secret",
            expectedExitCode = 1,
        )
        check(passwordOutput.contains("password login was removed")) {
            "auth login did not reject --password: $passwordOutput"
        }
        check(!passwordOutput.contains("secret")) {
            "auth login rejection leaked password argument: $passwordOutput"
        }
        val removedOptionOutput = runChecked(
            smokeDir.resolve("node_modules/.bin/dsbuilder-mcp").absolutePath,
            "serve", "--api-url", "http://localhost:9", expectedExitCode = 1,
        )
        check(removedOptionOutput.contains("Set DSBUILDER_API_URL"))
        val statusOutput = runChecked(
            smokeDir.resolve("node_modules/.bin/dsbuilder-mcp").absolutePath,
            "auth",
            "status",
            expectedExitCode = 1,
        )
        check(statusOutput.contains("Not logged in")) {
            "auth status did not report missing session: $statusOutput"
        }
        check(!statusOutput.contains("token", ignoreCase = true)) {
            "auth status unexpectedly contained token-like text: $statusOutput"
        }
        runChecked(
            smokeDir.resolve("node_modules/.bin/dsbuilder-mcp").absolutePath,
            "auth",
            "logout",
        )
        val serveBuilder = ProcessBuilder(smokeDir.resolve("node_modules/.bin/dsbuilder-mcp").absolutePath, "serve")
            .directory(smokeDir)
            .redirectErrorStream(true)
        serveBuilder.environment()["HOME"] = homeDir.absolutePath
        serveBuilder.environment().remove("DSBUILDER_API_KEY")
        serveBuilder.environment()["DSBUILDER_API_URL"] = "http://localhost:9"
        val serveProcess = serveBuilder.start()
        val reader = serveProcess.inputStream.bufferedReader()
        serveProcess.outputStream.bufferedWriter().use { writer ->
            writer.appendLine(
                """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"smoke","version":"0"}}}
                """.trimIndent(),
            )
            writer.appendLine("""{"jsonrpc":"2.0","method":"notifications/initialized","params":{}}""")
            writer.appendLine("""{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""")
            writer.appendLine("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"missing_tool","arguments":{}}}""")
            writer.appendLine(
                """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"design_system_get_context","arguments":{"designSystem":"dsbuilder://projects/project-headless/design-systems/550e8400-e29b-41d4-a716-446655440000?version=1.0.0&platform=compose"}}}""",
            )
            writer.appendLine(
                """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"design_system_get_context","arguments":{}}}""",
            )
            writer.appendLine(
                """{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"icons_search","arguments":{"query":"close","size":12}}}""",
            )
            writer.flush()

            val initializeResponse = reader.readLine() ?: error("Missing initialize response from dsbuilder-mcp serve.")
            val toolsResponse = reader.readLine() ?: error("Missing tools/list response from dsbuilder-mcp serve.")
            val unknownToolResponse = reader.readLine() ?: error("Missing unknown tool response from dsbuilder-mcp serve.")
            val explicitContextResponse = reader.readLine() ?: error("Missing explicit context response.")
            val missingContextResponse = reader.readLine() ?: error("Missing context error response.")
            val iconError = reader.readLine() ?: error("Missing icon search response.")
            check(iconError.contains("INVALID_ARGUMENT")) { "Invalid icon size was accepted: $iconError" }
            check(initializeResponse.contains(""""id":1""")) {
                "Initialize response did not contain id 1: $initializeResponse"
            }
            check(initializeResponse.contains(""""version":"0.2.0"""")) {
                "Initialize response did not contain server version: $initializeResponse"
            }
            check(toolsResponse.contains(""""id":2""")) {
                "tools/list response did not contain id 2: $toolsResponse"
            }
            check(toolsResponse.contains("design_system_get_context")) {
                "tools/list response did not contain design_system_get_context: $toolsResponse"
            }
            check(toolsResponse.contains("project_get_status")) {
                "tools/list response did not contain project_get_status: $toolsResponse"
            }
            check(toolsResponse.contains("tokens_list")) {
                "tools/list response did not contain tokens_list: $toolsResponse"
            }
            check(toolsResponse.contains("component_config_get")) {
                "tools/list response did not contain component_config_get: $toolsResponse"
            }
            val modelToolNames = Regex(""""name":"([a-z_]+)"""")
                .findAll(toolsResponse).map { it.groupValues[1] }.toList()
            check(modelToolNames.size == 65 && modelToolNames.toSet().size == 65) {
                "Expected exactly 65 distinct tools: $modelToolNames"
            }
            listOf(
                "design_system_versions_list", "design_system_version_get", "design_system_changes_list",
                "projects_list", "design_systems_list", "icons_search",
                "tenants_list", "token_groups_list", "palette_get",
                "design_document_get", "design_document_create", "design_document_update",
                "documentation_publications_list", "component_configurations_list", "component_tokens_get",
                "color_token_values_update", "component_property_set", "token_edit_data_get",
            ).forEach { name -> check(name in modelToolNames) { "Missing tool: $name" } }
            check(toolsResponse.contains("appearanceId")) {
                "Appearance variation schema is missing appearanceId"
            }
            check("token_update" in modelToolNames && "component_configuration_update" in modelToolNames) {
                "Editor mutations are missing from tools/list"
            }
            check("state_create" !in modelToolNames && "variation_create" !in modelToolNames) {
                "Global catalog mutations must not be registered"
            }
            check(Regex(""""readOnlyHint":false""").findAll(toolsResponse).count() == 32) {
                "Mutation annotations must identify exactly 32 write tools"
            }
            val schemaResponseFile = smokeDir.resolve("tools-response.json")
            schemaResponseFile.writeText(toolsResponse)
            runChecked(
                "node", "-e",
                """
                const response = JSON.parse(require('fs').readFileSync(process.argv[1], 'utf8'));
                const editors = response.result.tools.filter(t => t.annotations.readOnlyHint === false ||
                    t.name === 'token_edit_data_get' || t.name === 'component_editor_get');
                if (editors.length !== 34 || editors.some(t => t.inputSchema.additionalProperties !== false)) {
                    throw Error('Editor tools must publish closed object roots');
                }
                """.trimIndent(),
                schemaResponseFile.absolutePath,
            )
            check(unknownToolResponse.contains(""""id":3""")) {
                "unknown tool response did not contain id 3: $unknownToolResponse"
            }
            check(unknownToolResponse.contains(""""error"""")) {
                "unknown tool response did not contain protocol error: $unknownToolResponse"
            }
            check(!unknownToolResponse.contains(""""result"""")) {
                "unknown tool response returned tool result instead of protocol error: $unknownToolResponse"
            }
            check(explicitContextResponse.contains("BACKEND_UNAVAILABLE")) {
                "Explicit public context must attempt the unavailable backend without requiring login: $explicitContextResponse"
            }
            check(missingContextResponse.contains("CONTEXT_REQUIRED")) {
                "Missing context did not return CONTEXT_REQUIRED: $missingContextResponse"
            }
        }
        if (!serveProcess.waitFor(10, TimeUnit.SECONDS)) {
            serveProcess.destroyForcibly()
            error("dsbuilder-mcp serve did not exit after EOF stdin.")
        }
        check(serveProcess.exitValue() == 0) {
            "dsbuilder-mcp serve exited with ${serveProcess.exitValue()}: " +
                serveProcess.errorStream.readBytes().decodeToString()
        }
    }
}
