plugins {
    java
    id("com.gradleup.shadow") version "9.2.2"
}

dependencies {
    implementation(files("out/shrunk.jar"))
}

// The glass and its libraries in one jar, with the libraries moved under app.morphe.iosglass.lib, so they never
// clash with the copies of the same libraries inside the patched app.
tasks.shadowJar {
    archiveFileName.set("ios-glass.jar")
    destinationDirectory.set(layout.projectDirectory.dir("dist"))
    val prefix = "app.morphe.iosglass.lib"
    // The window extensions and sidecar are given by the device, under their own names.
    relocate("androidx", "$prefix.androidx") {
        exclude("androidx.window.extensions.**")
        exclude("androidx.window.sidecar.**")
    }
    listOf("kotlin", "kotlinx", "com.kyant", "org.jetbrains", "org.jspecify", "com.google.common",
        "org.intellij", "_COROUTINE", "android.support").forEach { relocate(it, "$prefix.$it") }
    exclude("META-INF/**", "**/*.kotlin_builtins", "**/*.kotlin_module", "DebugProbesKt.bin")
}
