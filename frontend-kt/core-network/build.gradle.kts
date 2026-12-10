import java.net.URI

plugins {
    id("convention.kotlin-multiplatform-node-library")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val builtApiUrl = providers.environmentVariable("DSBUILDER_API_URL")
    .map { it.takeIf(String::isNotBlank) ?: "https://gateway.design-system-builder.ru" }
    .orElse("https://gateway.design-system-builder.ru")
val apiUrlDirectory = layout.buildDirectory.dir("generated/apiUrl")
val generateApiUrlConfig by tasks.registering {
    inputs.property("apiUrl", builtApiUrl)
    outputs.dir(apiUrlDirectory)
    doLast {
        val apiUrl = builtApiUrl.get()
        val uri = runCatching { URI(apiUrl) }.getOrNull()
        require(uri != null && uri.scheme in listOf("http", "https") && !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) {
            "DSBUILDER_API_URL must be an absolute HTTP(S) URL without credentials, query or fragment"
        }
        val literal = apiUrl.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$")
        val output = apiUrlDirectory.get().file("com/dsbuilder/frontend/core/network/BuiltApiUrl.kt").asFile
        output.parentFile.mkdirs()
        output.writeText(
            "package com.dsbuilder.frontend.core.network\n\n" +
                "/** Адрес backend, встроенный при сборке. */\n" +
                "internal const val BUILT_API_URL: String = \"$literal\"\n",
        )
    }
}

kotlin {
    macosArm64()
    macosX64()
    mingwX64()

    sourceSets {
        commonMain {
            kotlin.srcDir(generateApiUrlConfig.map { apiUrlDirectory.get() })
        }

        commonMain.dependencies {
            // ApiUrlResolver's public constructor takes EnvironmentReader, and
            // KtorAuthenticatedHttpClientFactory's public constructor takes a `() -> HttpClient`:
            // both cross this module's public API, so consumers need them transitively.
            api(projects.coreAuth)
            api(libs.ktor.client.core)
            implementation(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.serialization.json)
        }

        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
    }
}
