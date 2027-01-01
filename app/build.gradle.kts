import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.jetbrains.kotlin.android)
    alias(libs.plugins.jetbrains.kotlin.compose)
}

val localSigningProperties = Properties()
val localSigningPropertiesFile = file("signing/signing.properties")
if (localSigningPropertiesFile.exists()) {
    localSigningPropertiesFile.inputStream().use { localSigningProperties.load(it) }
}

val envOrProperty: (String, String) -> String? = { environmentName, propertyName ->
    System.getenv(environmentName)?.takeIf { it.isNotBlank() }
        ?: localSigningProperties.getProperty(propertyName)?.takeIf { it.isNotBlank() }
}

val configuredStoreFile = System.getenv("ANDROID_KEYSTORE_PATH")
    ?.takeIf { it.isNotBlank() }
    ?.let { path -> file(path) }
    ?: localSigningProperties.getProperty("storeFile")
        ?.takeIf { it.isNotBlank() }
        ?.let { path -> file(path) }
    ?: file("signing/mimi-dev.p12")

val configuredStoreType = envOrProperty("ANDROID_KEYSTORE_TYPE", "storeType") ?: "PKCS12"
val configuredStorePassword = envOrProperty("ANDROID_KEYSTORE_PASSWORD", "storePassword").orEmpty()
val configuredKeyAlias = envOrProperty("ANDROID_KEY_ALIAS", "keyAlias") ?: "mimi-dev"
val configuredKeyPassword = envOrProperty("ANDROID_KEY_PASSWORD", "keyPassword")
    ?: configuredStorePassword

android {
    namespace = "jp.pokoai.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "jp.pokoai.app"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        create("dev") {
            storeFile = configuredStoreFile
            storeType = configuredStoreType
            storePassword = configuredStorePassword
            keyAlias = configuredKeyAlias
            keyPassword = configuredKeyPassword
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("dev")
        }
        getByName("release") {
            signingConfig = signingConfigs.getByName("dev")
        }
    }

    buildFeatures {
        compose = true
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
    implementation(project(":lib"))
    implementation(libs.androidx.activity)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jsoup:jsoup:1.18.3")
}
