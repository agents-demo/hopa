plugins {
    id("hopa.kotlin-jvm")
    alias(libs.plugins.kotlin.serialization)
    application
}

application {
    mainClass.set("com.hopa.awbridge.MainKt")
}

// Reuse the exact Android engine Kotlin wrappers on the host JVM (zero Android deps).
sourceSets {
    main {
        kotlin {
            srcDir("../../../apps/android/engine/mmbert/src/main/kotlin")
            srcDir("../../../apps/android/engine/llama/src/main/kotlin")
            include("com/hopa/awbridge/**/*.kt")
            include("com/hopa/mmbert/PackedMmBertScorer.kt")
            include("com/hopa/engine/llama/LlamaVlmEngine.kt")
            include("com/hopa/engine/llama/TokenSink.kt")
        }
    }
}

dependencies {
    implementation(project(":agent"))
    implementation(project(":observation"))
    implementation(project(":runlog"))
    implementation(project(":catalog"))
    implementation(project(":inference"))
    implementation(project(":contracts"))
    implementation(project(":decision"))

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
}
