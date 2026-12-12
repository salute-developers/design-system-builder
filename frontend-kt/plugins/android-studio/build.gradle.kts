import org.gradle.jvm.toolchain.JavaLanguageVersion
import tasks.VerifyOsrApiAction
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask
import org.jetbrains.intellij.platform.gradle.tasks.RunIdeTask

plugins {
    id("convention.intellij-platform-module")
    id("org.jetbrains.kotlin.plugin.serialization")
}

private val composeMultiplatformVersion = libs.versions.compose.multiplatform.get()

// `ui-desktop` зависит от skiko API (`skiko-awt`) транзитивно, но не от платформенного
// native-рантайма — обычно его добавляет `compose.desktop.currentOs` из Gradle-плагина
// `org.jetbrains.compose`, который мы здесь не подключаем (конфликтует с IntelliJ Platform
// Gradle Plugin при апдейте, см. design.md). Без явного добавления рантайма ComposePanel падает
// в runtime с `LibraryLoadException: Cannot find libskiko-<os>.dylib.sha256`. Версия должна
// совпадать с той, что тянет `ui-desktop:$composeMultiplatformVersion` (проверено через POM).
private val skikoVersion = "0.9.4.2"

dependencies {
    implementation(projects.coreDomain)
    implementation(projects.coreNetwork)
    implementation(projects.coreAuth)
    implementation(projects.coreApplication)
    implementation(projects.featureProjects)
    implementation(projects.featureDs)
    implementation(projects.featureTheme)
    implementation(projects.featureAuth)
    implementation("io.github.salute-developers:sdds-serv-compose:0.43.0")
    implementation("io.github.salute-developers:sdds-uikit-compose:0.51.0")
    implementation("io.github.salute-developers:sdds-icons-compose:0.5.0")
    implementation(libs.kotlinx.coroutines.core)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:${libs.versions.kotlinx.coroutines.get()}")
    implementation(libs.ktor.client.cio)
    implementation(libs.kotlinx.serialization.json)
    implementation("org.jetbrains.compose.runtime:runtime-desktop:$composeMultiplatformVersion")
    implementation("org.jetbrains.compose.foundation:foundation-desktop:$composeMultiplatformVersion")
    implementation("org.jetbrains.compose.ui:ui-desktop:$composeMultiplatformVersion")
    runtimeOnly("org.jetbrains.skiko:skiko-awt-runtime-macos-arm64:$skikoVersion")
    runtimeOnly("org.jetbrains.skiko:skiko-awt-runtime-macos-x64:$skikoVersion")
    runtimeOnly("org.jetbrains.skiko:skiko-awt-runtime-windows-x64:$skikoVersion")
    runtimeOnly("org.jetbrains.skiko:skiko-awt-runtime-linux-x64:$skikoVersion")

    testImplementation(libs.ktor.client.mock)

    intellijPlatform {
        androidStudio("2024.3.2.15")
        // В bundled JBR Android Studio нет JCEF, необходимого превью в песочнице.
        val needsJcef = providers.gradleProperty("idePluginUseJcefRuntime").map(String::toBooleanStrict)
            .getOrElse(gradle.startParameter.taskNames.any { requested ->
                val owner = requested.substringBeforeLast(':', "")
                val pluginTask = owner == project.path || owner == project.path.removePrefix(":")
                (owner.isEmpty() || pluginTask) && requested.substringAfterLast(':') in setOf(
                    "test", "jvmTest", "integrationTest", "jvmIntegrationTest", "allTests", "testAll",
                    "unitTestAll", "build", "buildAll", "check", "verifyFast", "verifyFull", "runIde",
                )
            })
        if (needsJcef) jetbrainsRuntime("21.0.6b895.109", variant = "jcef")
    }
}

intellijPlatform {
    pluginVerification {
        ides {
            val localIde = providers.gradleProperty("idePluginVerificationPath").orNull
            val version = providers.gradleProperty("idePluginVerificationVersion").orNull
            when {
                localIde != null -> local(localIde)
                version != null -> create(IntelliJPlatformType.AndroidStudio, version)
                else -> listOf(
                    "2024.3.2.15",
                    "2025.1.4.8",
                    "2025.2.2.7",
                    "2025.3.4.7",
                    "2026.1.4.8",
                ).forEach { create(IntelliJPlatformType.AndroidStudio, it) }
            }
        }
    }
    pluginConfiguration {
        name = "DS Builder"
        version = providers.gradleProperty("idePluginVersion").orElse("0.1.0-dev")
        ideaVersion {
            sinceBuild = "243"
            untilBuild = "261.*"
        }
    }
}

tasks.named<RunIdeTask>("runIde") {
    environment(
        "DSBUILDER_API_URL",
        providers.environmentVariable("DSBUILDER_API_URL").orElse("http://localhost:8080").get(),
    )
}

tasks.register<Exec>("releaseToolsTest") {
    group = "verification"
    description = "Проверяет упаковку и неизменяемость выпуска IDEA-плагина."
    commandLine("python3", "-m", "unittest", "discover", "-s", "distribution/tests")
}

tasks.named("check") { dependsOn("releaseToolsTest") }

// Plugin Verifier cannot see reflected method calls, so also check their exact target ABI.
tasks.named<VerifyPluginTask>("verifyPlugin") {
    providers.gradleProperty("idePluginArchive").orNull?.let { archive ->
        // Explicit file input removes the inferred buildPlugin dependency in every verifier cell.
        archiveFile.set(layout.file(providers.provider { file(archive) }))
        javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
    }
    val verifierScript = layout.projectDirectory.file("distribution/verify_osr_api.py").asFile
    inputs.file(verifierScript)
    doFirst(
        objects.newInstance<VerifyOsrApiAction>(
            verifierScript,
            "${System.getProperty("java.home")}/bin/javap",
        ),
    )
}
