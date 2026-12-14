plugins {
    id("convention.feature-module")
    id("convention.detekt")
    id("convention.spotless")
}

dependencies {
    implementation("com.dsbuilder.authorization:authorization-core")
    implementation(project(":core"))
    implementation(libs.exposed.json)
    implementation(libs.aws.s3)

    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.aws.url.connection.client)
    testImplementation(libs.kotlin.test.junit)
}

tasks.processResources {
    eachFile { path = "dsbuilder/ds/seeds/$path" }
    includeEmptyDirs = false
}

// Общая фикстура генератора читается VariationCoreRulesTest по внешнему пути.
tasks.withType<Test>().matching { it.name == "test" || it.name == "integrationTest" }.configureEach {
    inputs.file("../../../js/cli/src/web-mapping/__fixtures__/variation-core-rules.json")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
