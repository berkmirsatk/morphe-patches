plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "app.morphe.iosglass"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    api("io.github.kyant0:backdrop:2.0.2")
    api("io.github.kyant0:shapes:1.2.1")
    api("org.jetbrains.compose.foundation:foundation:1.13.0")
    api("org.jetbrains.compose.ui:ui:1.13.0")
    api("androidx.lifecycle:lifecycle-runtime:2.10.0")
    api("androidx.savedstate:savedstate:1.4.0")
}
