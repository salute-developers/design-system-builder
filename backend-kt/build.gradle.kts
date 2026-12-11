plugins {
    id("convention.root-project")
}

val productBuilds = gradle.includedBuilds.filter { it.name != "build-system" }

val testLocalInfrastructure by tasks.registering(Exec::class) {
    group = "verification"
    description = "Checks local runtime helpers without Docker or external services."
    workingDir(rootDir.parentFile)
    environment("PYTHONDONTWRITEBYTECODE", "1")
    commandLine("python3", "-m", "unittest", "discover", "-s", "e2e/tests")
}

tasks.register("verifyFast") {
    group = "verification"
    description = "Runs backend static checks and fast JVM unit tests without external infrastructure."
    dependsOn(":architecture-tests:test")
    dependsOn("detektAll", "spotlessCheckAll")
    dependsOn("unitTestAll")
    dependsOn(testLocalInfrastructure)
    dependsOn(productBuilds.map { it.task(":unitTestAll") })
}

tasks.register("verifyFull") {
    group = "verification"
    description = "Runs FAST verification and builds every backend product."
    dependsOn("verifyFast")
    dependsOn(productBuilds.map { it.task(":testAll") })
    dependsOn(productBuilds.map { it.task(":buildAll") })
}
