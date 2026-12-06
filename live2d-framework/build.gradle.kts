plugins {
    alias(libs.plugins.android.library)
}

val maxCompileSdk = project.findProperty("max.compileSdk")?.toString()?.trim()?.toIntOrNull() ?: 36

android {
    namespace = "com.live2d.sdk.cubism.framework"
    compileSdk = maxCompileSdk

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Live2D Core is bundled by the :app module; the framework only compiles against it.
    compileOnly(fileTree(mapOf("dir" to "../app/libs", "include" to listOf("*.aar"))))
}
