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

    namespace = "com.hopa.capabilities"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        minSdk = 29
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.useJUnitPlatform()
                it.systemProperty(
                    "overlay.snapshot.record",
                    providers.gradleProperty("overlay.snapshot.record").orElse("false").get(),
                )
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Android-only capabilities; the embedded engine must not pull the PC
    // bridge (FR-006), and nothing here imports it.
    api(project(":observation"))
    api(project(":contracts"))
    implementation(project(":catalog"))
    implementation(project(":decision"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // On-device OCR for screens whose accessibility tree carries no text.
    implementation(libs.mlkit.text.recognition)
    // On-device subject cut-out for the camera studio. Runs through Play
    // services, so the model is downloaded once and nothing is uploaded.
    implementation(libs.mlkit.subject.segmentation)
    // Wireless-debugging pairing inside the app: adb pair (SPAKE2) and the TLS
    // connection to adbd. Apache-2.0 (dual licensed with GPL).
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1") {
        // libadb pins bcprov-jdk15to18; core/backend supplies bcprov-jdk18on.
        // Both jars carry the same org.bouncycastle classes, so keep one.
        exclude(group = "org.bouncycastle", module = "bcprov-jdk15to18")
    }
    // Pairing derives a key with a Conscrypt method that Android 17 removed from
    // the platform jar. The public library keeps it, and libadb uses it when it
    // is on the classpath (SslUtils.isCustomConscrypt).
    implementation("org.conscrypt:conscrypt-android:2.9.0")

    testImplementation(libs.junit)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.junitVintage)
    testImplementation(libs.kotlinx.coroutines.core)

    // BackgroundDisplayTest drives the helper on a real phone from this module,
    // where ShellClient and the display code live.
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation(libs.kotlinx.coroutines.core)
    // androidx.test refers to these annotations; R8 needs them on the test
    // classpath or it refuses to minify the instrumentation APK.
    androidTestImplementation("com.google.errorprone:error_prone_annotations:2.27.1")
}
