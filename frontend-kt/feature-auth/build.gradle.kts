plugins {
    id("convention.kotlin-multiplatform-node-library")
}

kotlin {
    macosArm64()
    macosX64()
    mingwX64()

    sourceSets {
        commonMain.dependencies {
            api(projects.coreAuth)
            api(projects.coreNetwork)
            // OAuth use case'ы публично принимают CoroutineDispatcher.
            api(libs.kotlinx.coroutines.core)
            api(libs.koin.core)
        }

        jvmTest.dependencies {
            implementation(libs.kotlinx.serialization.json)
        }

        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

// Контракт OAuth читает файлы вне модуля: они обязаны инвалидировать Test cache.
tasks.named<Test>("jvmTest") {
    inputs.dir(rootProject.file("../backend-kt/identity-gateway/keycloak"))
        .withPropertyName("oauthKeycloakContract")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(rootProject.file("../backend-kt/identity-gateway/gateway"))
        .withPropertyName("oauthGatewayContract")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(rootProject.file("../backend-kt/docker-compose.local.yml"))
        .withPropertyName("oauthLocalComposeContract")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
