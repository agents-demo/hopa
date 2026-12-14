plugins {
    alias(libs.plugins.android.library)
    id("hopa.ktlint")
}

android {
    namespace = "com.hopa.embed"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        minSdk = 29
    }

    testOptions {
        unitTests.all { it.useJUnitPlatform() }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // The shared turn wiring; no app types and none of the excluded modules
    // (bridge, backend, board, spaces, local models, Compose UI, FCM, Wear, Car).
    implementation(project(":agent"))
    implementation(project(":catalog"))
    implementation(project(":contracts"))
    implementation(project(":decision"))
    implementation(project(":runlog"))
    implementation(project(":observation"))
    implementation(project(":runtime"))
    implementation(project(":inference"))
    implementation(project(":stores"))
    implementation(project(":data"))
    implementation(project(":platform:approval"))
    implementation(project(":capabilities"))
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(kotlin("reflect"))
}
