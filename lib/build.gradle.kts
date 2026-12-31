plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.jetbrains.kotlin.android)
}

val vulkanHeaders = System.getenv("VULKAN_HEADERS_DIR")
    ?: file("../native/Vulkan-Headers/include").absolutePath
val spirvHeaders = System.getenv("SPIRV_HEADERS_DIR")
    ?: file("../native/SPIRV-Headers/include").absolutePath
val llamaSource = System.getenv("LLAMA_SRC_DIR")
    ?: file("../native/llama.cpp").absolutePath

android {
    namespace = "com.arm.aichat"
    compileSdk = 36
    ndkVersion = "29.0.13113456"

    defaultConfig {
        minSdk = 28
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                arguments += "-DCMAKE_BUILD_TYPE=Release"
                arguments += "-DBUILD_SHARED_LIBS=ON"
                arguments += "-DLLAMA_SRC_DIR=$llamaSource"
                arguments += "-DLLAMA_BUILD_APP=OFF"
                arguments += "-DLLAMA_BUILD_COMMON=ON"
                arguments += "-DLLAMA_BUILD_TESTS=OFF"
                arguments += "-DLLAMA_BUILD_TOOLS=OFF"
                arguments += "-DLLAMA_BUILD_EXAMPLES=OFF"
                arguments += "-DLLAMA_BUILD_SERVER=OFF"
                arguments += "-DLLAMA_BUILD_UI=OFF"
                arguments += "-DLLAMA_CURL=OFF"
                arguments += "-DLLAMA_OPENSSL=OFF"
                arguments += "-DGGML_NATIVE=OFF"
                arguments += "-DGGML_OPENMP=OFF"
                arguments += "-DGGML_LLAMAFILE=OFF"
                arguments += "-DGGML_BACKEND_DL=ON"
                arguments += "-DGGML_CPU_ALL_VARIANTS=ON"
                arguments += "-DGGML_CPU_KLEIDIAI=ON"
                arguments += "-DGGML_VULKAN=ON"
                arguments += "-DVulkan_INCLUDE_DIR=$vulkanHeaders"
                arguments += "-DSPIRV_HEADERS_INCLUDE_DIR=$spirvHeaders"
                arguments += "-DCMAKE_FIND_ROOT_PATH_MODE_PACKAGE=BOTH"
                arguments += "-DCMAKE_C_FLAGS=-I$vulkanHeaders -I$spirvHeaders"
                arguments += "-DCMAKE_CXX_FLAGS=-I$vulkanHeaders -I$spirvHeaders"
            }
        }
        aarMetadata {
            minCompileSdk = 35
        }
    }

    externalNativeBuild {
        cmake {
            path("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        jvmToolchain(17)
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
}
