plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val enableLlamaNative = (findProperty("enableLlamaNative")?.toString() ?: "true").toBoolean()

android {
    namespace = "com.nitin.jarvis"
    compileSdk = 35
    if (enableLlamaNative) {
        ndkVersion = "27.2.12479018"
    }

    defaultConfig {
        applicationId = "com.nitin.jarvis"
        minSdk = 26
        targetSdk = 35
        versionCode = 41
        versionName = "2.9.12"
        buildConfigField("boolean", "LLAMA_NATIVE_ENABLED", enableLlamaNative.toString())

        if (enableLlamaNative) {
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
            externalNativeBuild {
                cmake {
                    arguments += listOf(
                        "-DCMAKE_BUILD_TYPE=Release",
                        "-DGGML_NATIVE=OFF",
                        "-DGGML_OPENMP=OFF",
                        "-DGGML_LLAMAFILE=OFF",
                        "-DLLAMA_OPENSSL=OFF",
                        "-DLLAMA_BUILD_TESTS=OFF",
                        "-DLLAMA_BUILD_EXAMPLES=OFF",
                        "-DLLAMA_BUILD_TOOLS=OFF",
                        "-DLLAMA_BUILD_SERVER=OFF"
                    )
                }
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    if (enableLlamaNative) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
