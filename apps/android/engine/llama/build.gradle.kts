plugins {
    alias(libs.plugins.android.library)
    id("hopa.ktlint")
}

// One ABI for an emulator-only local build keeps the native build and APK smaller.
val evalAbi = providers.gradleProperty("hopa.abi").orNull?.trim()?.takeIf { it.isNotEmpty() }
val overrideNdk = providers.gradleProperty("hopa.ndk").orNull?.trim()?.takeIf { it.isNotEmpty() }
val overrideLlamaSrc = providers.gradleProperty("hopa.llamaSrc").orNull?.trim()?.takeIf { it.isNotEmpty() }
val enableX86Avx2 = providers.gradleProperty("hopa.x86Avx2").orNull?.equals("true", ignoreCase = true) == true

android {
    namespace = "com.hopa.localmodel"
    compileSdk = 37
    compileSdkMinor = 1
    ndkVersion = overrideNdk ?: "28.2.13676358"

    defaultConfig {
        minSdk = 29

        ndk {
            // The phone ships arm64 only; the emulator needs x86_64 to be testable.
            abiFilters += evalAbi?.let { listOf(it) } ?: listOf("arm64-v8a", "x86_64")
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17")
                arguments += listOf("-DANDROID_STL=c++_shared")
                if (overrideLlamaSrc != null) {
                    arguments += "-DLLAMA_SRC_DIR=$overrideLlamaSrc"
                }
                if (enableX86Avx2) {
                    arguments += "-DHOPA_X86_AVX2=ON"
                }
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":inference"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
}
