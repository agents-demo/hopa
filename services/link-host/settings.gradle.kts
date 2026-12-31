pluginManagement {
    includeBuild("../../build-logic")
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
    versionCatalogs {
        create("libs") {
            from(files("../../apps/android/gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "hopa-link-host"

include(":contracts")
project(":contracts").projectDir = file("../../core/contracts")
include(":inference")
project(":inference").projectDir = file("../../core/inference")
include(":backend")
project(":backend").projectDir = file("../../core/backend")

// The backend service is a test-only dependency: the integration tests run the
// real routes and stores against Testcontainers Postgres.
include(":backend-service")
project(":backend-service").projectDir = file("../backend")
