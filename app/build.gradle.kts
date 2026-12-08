plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.services)
}

val maxCompileSdk = project.findProperty("max.compileSdk")?.toString()?.trim()?.toIntOrNull() ?: 36

android {
    namespace = "com.max.assistant"
    compileSdk = maxCompileSdk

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
    val configuredStoreType = (System.getenv("RELEASE_STORE_TYPE")
        ?: project.findProperty("RELEASE_STORE_TYPE")?.toString())
        ?.trim()
        ?.lowercase()
        .orEmpty()
    val releaseKeystoreFile = releaseKeystorePath.takeIf { it.isNotEmpty() }?.let { file(it) }
    val releaseStoreType = when {
        configuredStoreType.isNotEmpty() -> configuredStoreType
        releaseKeystoreFile != null && releaseKeystoreFile.isFile -> {
            val header = releaseKeystoreFile.inputStream().use { stream ->
                ByteArray(4).also { buf ->
                    val read = stream.read(buf)
                    if (read < 4) buf.fill(0)
                }
            }
            val isJksMagic = header[0] == 0xFE.toByte() &&
                header[1] == 0xED.toByte() &&
                header[2] == 0xFE.toByte() &&
                header[3] == 0xED.toByte()
            if (isJksMagic) {
                "jks"
            } else {
                when (releaseKeystoreFile.extension.lowercase()) {
                    "jks" -> "jks"
                    "p12", "pfx", "pkcs12" -> "pkcs12"
                    else -> "pkcs12"
                }
            }
        }
        else -> "pkcs12"
    }
    val hasReleaseSigning = releaseKeystoreFile != null &&
        releaseKeystoreFile.isFile &&
        releaseKeystoreFile.canRead() &&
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
                storeType = releaseStoreType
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

    gradle.taskGraph.whenReady {
        val releaseTasks = allTasks.any { task ->
            task.path == ":app:assembleRelease" ||
                task.path == ":app:bundleRelease" ||
                task.path == ":app:packageRelease" ||
                task.path == ":app:packageReleaseBundle"
        }
        if (releaseTasks && !hasReleaseSigning) {
            val missing = buildList {
                if (releaseKeystorePath.isEmpty()) {
                    add("RELEASE_KEYSTORE_PATH")
                } else if (releaseKeystoreFile == null || !releaseKeystoreFile.isFile || !releaseKeystoreFile.canRead()) {
                    add("RELEASE_KEYSTORE_PATH (file missing or unreadable)")
                }
                if (releaseStorePassword.isEmpty()) add("RELEASE_STORE_PASSWORD")
                if (releaseKeyAlias.isEmpty()) add("RELEASE_KEY_ALIAS")
                if (releaseKeyPassword.isEmpty()) add("RELEASE_KEY_PASSWORD")
            }
            throw GradleException(
                "Release signing is not configured. Missing signing parameter(s): ${missing.joinToString(", ")}"
            )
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
                test.maxParallelForks = 1
                val robolectricRepoId = (System.getProperty("robolectric.dependency.repo.id")
                    ?: project.findProperty("robolectric.dependency.repo.id")?.toString())
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: "central"
                val robolectricRepoUrl = (System.getProperty("robolectric.dependency.repo.url")
                    ?: project.findProperty("robolectric.dependency.repo.url")?.toString())
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: "https://repo.maven.apache.org/maven2"
                test.systemProperty("robolectric.dependency.repo.id", robolectricRepoId)
                test.systemProperty("robolectric.dependency.repo.url", robolectricRepoUrl)
                (System.getProperty("maven.repo.local")
                    ?: project.findProperty("maven.repo.local")?.toString())
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { localRepo -> test.systemProperty("maven.repo.local", localRepo) }
                test.systemProperty("sun.net.client.defaultConnectTimeout", "60000")
                test.systemProperty("sun.net.client.defaultReadTimeout", "60000")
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

    // On-device OCR (Latin + Hindi Devanagari)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.text.recognition.devanagari)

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
