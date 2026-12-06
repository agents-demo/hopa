plugins {
    id("hopa.kotlin-jvm")
    id("hopa.ktlint")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(project(":contracts"))
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.platform.launcher)
}
