import com.android.build.api.dsl.ApplicationExtension

// The tab bar of the iOS theme: Compose and Kyant's Liquid Glass, built by tools/ios-glass and moved under
// app.morphe.iosglass.lib, so they never clash with the libraries inside the app. An extension of its own,
// as the libraries hold too many methods to share one dex file with another extension.
dependencies {
    implementation(files("libs/ios-glass.jar"))
}

configure<ApplicationExtension> {
    namespace = "app.morphe.extension"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
