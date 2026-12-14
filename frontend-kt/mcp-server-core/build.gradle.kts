import java.util.Base64

plugins {
    id("convention.kotlin-multiplatform-node-library")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Embed the same static HTML in distributable JVM, JS and native binaries.
val widget = rootProject.layout.projectDirectory.file("../js/apps/client/src/features/aiChat/card.html")
val generatedWidgetDirectory = layout.buildDirectory.dir("generated/mcpWidget")
val generateMcpWidget by tasks.registering {
    inputs.file(widget)
    outputs.dir(generatedWidgetDirectory)
    doLast {
        val output = generatedWidgetDirectory.get().file("McpWidgetHtml.kt").asFile
        output.parentFile.mkdirs()
        val chunks = Base64.getEncoder().encodeToString(widget.asFile.readBytes()).chunked(8192)
        val literals = chunks.joinToString(",\n") { "\"${it}\"" }
        output.writeText(
            "package com.dsbuilder.frontend.mcpserver\n\n" +
                "internal val widgetHtml: String by lazy {\n" +
                "kotlin.io.encoding.Base64.decode(listOf($literals).joinToString(\"\")).decodeToString()\n}\n",
        )
    }
}

kotlin {
    val macosTargets = listOf(
        macosArm64(),
        macosX64(),
    )
    val windowsTarget = mingwX64()

    sourceSets {
        commonMain { kotlin.srcDir(generateMcpWidget.map { generatedWidgetDirectory.get() }) }
        commonMain.dependencies {
            implementation(projects.coreApplication)
            api(projects.featureComponents)
            api(projects.featureTheme)
            implementation(projects.featureDs)
            implementation(projects.featureProjects)
            implementation(projects.featureDocs)
            implementation(projects.featureStatus)
            implementation(libs.kotlinx.serialization.json)
        }

        commonTest.dependencies {
            implementation(projects.coreAuth)
            implementation(projects.coreNetwork)
            implementation(libs.kotlinx.coroutines.test)
        }

        val sdkMain by creating {
            dependsOn(commonMain.get())

            dependencies {
                implementation(libs.kotlin.sdk.server)
            }
        }

        jvmMain {
            dependsOn(sdkMain)
        }

        jsMain {
            dependsOn(sdkMain)

            dependencies {
                implementation(libs.kotlin.logging)
            }
        }

        mingwX64Main.dependencies {
            implementation(libs.kotlin.logging)
        }

        val macosMain by creating {
            dependsOn(sdkMain)
        }

        macosTargets.forEach { target ->
            target.compilations.getByName("main").defaultSourceSet.dependsOn(macosMain)
        }

        windowsTarget.compilations.getByName("main").defaultSourceSet.dependsOn(sdkMain)
    }
}
