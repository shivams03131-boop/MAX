plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.services)
}

android {
    namespace = "com.max.assistant"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aistudio.maxassistant.kxmpzq"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val releaseKeystorePath = (System.getenv("RELEASE_KEYSTORE_PATH")
        ?: project.findProperty("RELEASE_KEYSTORE_PATH")?.toString())
        ?.trim()
        .orEmpty()
    val releaseStorePassword = (System.getenv("RELEASE_STORE_PASSWORD")
        ?: project.findProperty("RELEASE_STORE_PASSWORD")?.toString())
        ?.trim()
        .orEmpty()
    val releaseKeyAlias = (System.getenv("RELEASE_KEY_ALIAS")
        ?: project.findProperty("RELEASE_KEY_ALIAS")?.toString())
        ?.trim()
        .orEmpty()
    val releaseKeyPassword = (System.getenv("RELEASE_KEY_PASSWORD")
        ?: project.findProperty("RELEASE_KEY_PASSWORD")?.toString())
        ?.trim()
        .orEmpty()
    val releaseKeystoreFile = releaseKeystorePath.takeIf { it.isNotEmpty() }?.let { file(it) }
    val hasReleaseSigning = releaseKeystoreFile != null &&
        releaseKeystoreFile.isFile &&
        releaseStorePassword.isNotEmpty() &&
        releaseKeyAlias.isNotEmpty() &&
        releaseKeyPassword.isNotEmpty()

    signingConfigs {
        getByName("debug") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
            val debugAppCheckToken = (System.getenv("APP_CHECK_DEBUG_TOKEN")
                ?: project.findProperty("APP_CHECK_DEBUG_TOKEN")?.toString())
                ?.trim()
                .orEmpty()
            val escapedDebugToken = debugAppCheckToken
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
            buildConfigField("String", "APP_CHECK_DEBUG_TOKEN", "\"$escapedDebugToken\"")
        }
        release {
            isMinifyEnabled = false
            // Never sign Release builds with debug.keystore; only attach release signingConfig
            // when protected RELEASE_KEYSTORE_* credentials are supplied.
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                test.maxHeapSize = "1536m"
                test.testLogging {
                    events("failed", "skipped")
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.coroutines.android)

    // Firebase (Analytics + AI Logic for Gemini Developer API + Variant-Scoped App Check)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.analytics)
    implementation(libs.firebase.ai)
    releaseImplementation(libs.firebase.appcheck.playintegrity)
    debugImplementation(libs.firebase.appcheck.debug)

    // Live2D Cubism SDK for Java (Core + Framework)
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
    implementation(project(":live2d-framework"))

    // Local JVM & Robolectric Testing
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
