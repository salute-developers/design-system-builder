plugins {
    id("convention.kotlin-multiplatform-node-library")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    macosArm64()
    macosX64()
    mingwX64()

    sourceSets {
        jsMain.dependencies { implementation(npm("fflate", "0.8.2")) }
        commonMain.dependencies {
            // GenerateComponentsCommand.platform публично оперирует TargetPlatform.
            api(projects.coreDomain)
            // GenerateComponentsUseCase публично возвращает PlatformRunResult.
            api(projects.corePlatform)
            // FetchSource/PushTarget expose ResolvedApiUrl (core-network) as a public property.
            api(projects.coreNetwork)
            implementation(projects.coreWorkspace)
            api(projects.coreApplication)
            // componentsApplicationModule(): Module is a public factory returning a Koin type.
            api(libs.koin.core)
            api(libs.kotlinx.serialization.json)
            implementation(libs.okio)
        }

        commonTest.dependencies {
            implementation(projects.coreAuth)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }

        val nativeMain by creating {
            dependsOn(commonMain.get())
        }

        getByName("macosArm64Main").dependsOn(nativeMain)
        getByName("macosX64Main").dependsOn(nativeMain)
        getByName("mingwX64Main").dependsOn(nativeMain)
    }
}

// Производный backend-ресурс создаётся тем же кодеком, что используется при components push.
tasks.withType<Test>().configureEach {
    systemProperty("composeSeed.root", providers.gradleProperty("composeSeedRoot")
        .getOrElse(rootProject.projectDir.parentFile.absolutePath))
}

tasks.register<Test>("generateComposeSeed") {
    val source = tasks.named<Test>("jvmTest")
    dependsOn("jvmTestClasses")
    testClassesDirs = source.get().testClassesDirs
    classpath = source.get().classpath
    filter { includeTestsMatching("*.ComposeSeedResourceTest") }
    systemProperty("composeSeed.update", "true")
    outputs.upToDateWhen { false }
}

// ComposeSeedResourceTest сверяет внешние исходники и ожидаемые backend-ресурсы.
// generateComposeSeed записывает ожидаемые файлы и не использует этот набор входов.
tasks.withType<Test>().matching { it.name == "jvmTest" || it.name == "jvmIntegrationTest" }.configureEach {
    val seedRoot = providers.gradleProperty("composeSeedRoot")
        .map { file(it) }.getOrElse(rootProject.projectDir.parentFile)
    inputs.dir(seedRoot.resolve("local-dev/design-system/components"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
    for (path in listOf(
        "local-dev/design-system/compose-seed-manifest.json",
        "local-dev/compose-preview/preview-compose-plugin.zip",
        "backend-kt/ds-service/feature-components/src/main/resources/compose-component-seeds.json",
        "backend-kt/ds-service/runtime/src/test/resources/compose-seed/core-import.json",
    )) {
        inputs.file(seedRoot.resolve(path)).withPathSensitivity(PathSensitivity.RELATIVE)
    }
}
