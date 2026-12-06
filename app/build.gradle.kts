plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    // Glance composables are compiled by the Compose compiler even though no Compose UI
    // is used; without this plugin every @Composable in the widget fails to compile.
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "dev.guttermonk.uvwidget"
    // 36 because androidx.core 1.17 requires it. compileSdk only governs which APIs are
    // visible at build time, so it is safe to move ahead of targetSdk.
    compileSdk = 36

    // Pinned because AGP otherwise asks for its own default (35.0.0) and tries to install
    // it. The Nix SDK is a read-only store path, so anything not declared in flake.nix
    // cannot appear — these two must name the same version.
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "dev.guttermonk.uvwidget"
        // 26 gives java.time natively, so :core needs no desugaring.
        minSdk = 26
        // Deliberately behind compileSdk: targetSdk is what opts the app into new runtime
        // behaviour, and none of that can be verified without a device to run it on.
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            // Left off until a release build can actually be run on a device: shrinking a
            // Glance + kotlinx.serialization app is exactly where silent runtime breakage
            // hides, and claiming it works untested would be worse than not enabling it.
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Needed for the config screen's Compose UI. The widgets themselves only need the
    // Compose *compiler* plugin above, not this.
    buildFeatures {
        compose = true
    }

    sourceSets["main"].java.srcDir("src/main/kotlin")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.glance.appwidget)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.core)
}
