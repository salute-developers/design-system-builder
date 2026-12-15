pluginManagement { repositories { mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories { mavenCentral() }
    versionCatalogs { create("libs") { from(files("../gradle/libs.versions.toml")) } }
}
rootProject.name = "feature-user-settings"
includeBuild("../build-system")
includeBuild("../authorization-core")

includeBuild("../runtime-contracts")
