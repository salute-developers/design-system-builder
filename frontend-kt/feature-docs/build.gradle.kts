plugins {
    id("convention.kotlin-multiplatform-node-library")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    macosArm64()
    macosX64()
    mingwX64()

    sourceSets {
        commonMain.dependencies {
            implementation(projects.coreDomain)
            implementation(projects.corePlatform)
            implementation(projects.coreNetwork)
            implementation(projects.coreWorkspace)
            implementation(projects.coreApplication)
            // docsApplicationModule(): Module is a public factory returning a Koin type.
            api(libs.koin.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.okio)
            implementation(libs.jetbrains.markdown)
        }

        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }

        val posixMain by creating {
            dependsOn(commonMain.get())
        }

        jvmMain {
            dependsOn(posixMain)
        }

        val posixTest by creating { dependsOn(commonTest.get()) }
        jvmTest.get().dependsOn(posixTest)
        getByName("macosArm64Test").dependsOn(posixTest)
        getByName("macosX64Test").dependsOn(posixTest)
        getByName("mingwX64Test").dependsOn(posixTest)

        val nativeMain by creating {
            dependsOn(posixMain)
        }

        getByName("macosArm64Main").dependsOn(nativeMain)
        getByName("macosX64Main").dependsOn(nativeMain)
        getByName("mingwX64Main").dependsOn(nativeMain)
    }
}
