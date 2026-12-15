plugins {
    id("hopa.kotlin-jvm")
    id("hopa.ktlint")
    id("hopa.publish")
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
}
