plugins { id("com.android.application") }
android {
    namespace = "app.morphe.iosglass.bundle"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { minSdk = 26; applicationId = "app.morphe.iosglass.bundle" }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies { implementation(project(":glass")) }

// Every class the glass needs at run time, as jars: the libraries, the glass, and the R classes of the app.
val collectClasses by tasks.registering {
    val view = configurations.getByName("releaseRuntimeClasspath").incoming.artifactView {
        attributes { attribute(org.gradle.api.attributes.Attribute.of("artifactType", String::class.java), "android-classes-jar") }
    }
    dependsOn("processReleaseResources")
    inputs.files(view.files)
    val out = layout.buildDirectory.dir("glass-classes")
    outputs.dir(out)
    doLast {
        val dir = out.get().asFile
        dir.deleteRecursively()
        dir.mkdirs()
        // Several libraries have jars of the same name, such as runtime.jar: each gets the name of its library.
        view.artifacts.artifacts.forEachIndexed { index, artifact ->
            val id = artifact.id.componentIdentifier.displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            artifact.file.copyTo(dir.resolve("$index-$id-${artifact.file.name}"), overwrite = true)
        }
        layout.buildDirectory.file("intermediates/compile_and_runtime_r_class_jar/release/processReleaseResources/R.jar")
            .get().asFile.copyTo(dir.resolve("R.jar"), overwrite = true)
    }
}

// The keep rules the libraries ship for R8.
val collectRules by tasks.registering(Sync::class) {
    val rules = configurations.getByName("releaseRuntimeClasspath").incoming.artifactView {
        attributes { attribute(org.gradle.api.attributes.Attribute.of("artifactType", String::class.java), "android-consumer-proguard-rules") }
    }.files
    from(rules)
    into(layout.buildDirectory.dir("glass-rules"))
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    var counter = 0
    eachFile { name = "rules-" + (counter++) + ".pro"; path = name }
    includeEmptyDirs = false
}
