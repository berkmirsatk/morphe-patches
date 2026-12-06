import com.android.build.api.dsl.LibraryExtension

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.protobuf)
}

configure<LibraryExtension> {
    namespace = "app.morphe.extension.shared.youtube"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.morphe.extensions.library)
    implementation(libs.androidx.javascriptengine)
    implementation(libs.gson)
    implementation(libs.hiddenapi)
    implementation(libs.protobuf.javalite)
    implementation(libs.quackjs.java)
    implementation(project(":extensions:shared:library"))
    // The tab bar of the iOS theme: Compose and Kyant's Liquid Glass, built by tools/ios-glass and moved under
    // app.morphe.iosglass.lib so they never clash with the libraries inside the app.
    api(files("libs/ios-glass.jar"))
    compileOnly(project(":extensions:shared-youtube:stub"))
}

protobuf {
    protoc {
        artifact = libs.protobuf.protoc.get().toString()
    }
    generateProtoTasks {
        all().forEach { task ->
            task.builtins {
                create("java") {
                    option("lite")
                }
            }
        }
    }
}
