import java.text.SimpleDateFormat
import java.util.Date

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    id("hopa.ktlint")
}

/**
 * The watch is a remote control for the phone, not a second agent: same
 * applicationId so the Wearable Data Layer pairs the two installs, a small
 * Compose surface, and nothing that talks to a model directly.
 */
android {
    namespace = "com.hopa.wear"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.hopa.android"
        minSdk = 30
        targetSdk = 36
        versionCode = (System.currentTimeMillis() / 1000L).toInt()
        versionName = "0.1.0-wear-" + SimpleDateFormat("yyMMdd-HHmm").format(Date())
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests.all { it.useJUnitPlatform() }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.wear.compose.material3)
    implementation(libs.play.services.wearable)
    implementation(libs.androidx.wear.tiles)
    implementation(libs.androidx.wear.protolayout)
    implementation(libs.androidx.wear.complications)
    implementation(libs.guava)

    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.platform.launcher)
}
