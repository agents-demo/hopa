plugins {
    alias(libs.plugins.android.library)
    id("hopa.ktlint")
    alias(libs.plugins.kotlin.serialization)
    id("hopa.publish")
}

android {
    publishing {
        singleVariant("release")
    }

    namespace = "com.hopa.embed"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        minSdk = 29
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.useJUnitPlatform() }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // The shared turn wiring and backend link; no app types and none of the
    // excluded modules (bridge, board, spaces, local models, Compose UI, FCM,
    // Wear, Car). EngineContainer is public (FR-007): its constructor and methods
    // expose these five modules' types, and the public backend link host exposes
    // :backend types, so consumers need them at compile time (api).
    // The backend link path (session and remote task runtime) lives here too so
    // the engine owns the shared RunGate it claims (003 FR-013).
    api(project(":agent"))
    api(project(":backend"))
    api(project(":catalog"))
    api(project(":contracts"))
    api(project(":decision"))
    api(project(":runlog"))
    implementation(project(":observation"))
    implementation(project(":runtime"))
    implementation(project(":inference"))
    implementation(project(":stores"))
    implementation(project(":data"))
    implementation(project(":platform:approval"))
    implementation(project(":capabilities"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.junitVintage)
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver)
    testImplementation(kotlin("reflect"))
}
