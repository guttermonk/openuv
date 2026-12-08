// Imported rather than fully qualified: inside this script `java` resolves to Gradle's own
// java extension, so `java.util.Properties` does not compile here.
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    // Glance composables are compiled by the Compose compiler even though no Compose UI
    // is used; without this plugin every @Composable in the widget fails to compile.
    alias(libs.plugins.compose.compiler)
}

/**
 * Release signing details, or null when this clone has no keystore.
 *
 * Optional on purpose. This is a public repository, so a fresh clone must still be able to
 * run `assembleRelease` — it just produces an unsigned APK. Making the keystore mandatory
 * would break the build for everyone who is not the maintainer.
 *
 * keystore.properties and the keystore itself are gitignored. See README for generating one.
 */
val releaseKeystore: Properties? =
    rootProject.file("keystore.properties")
        .takeIf { it.exists() }
        ?.let { file -> Properties().apply { file.inputStream().use(::load) } }

android {
    namespace = "dev.guttermonk.openuv"
    // 36 because androidx.core 1.17 requires it. compileSdk only governs which APIs are
    // visible at build time, so it is safe to move ahead of targetSdk.
    compileSdk = 36

    // Pinned because AGP otherwise asks for its own default (35.0.0) and tries to install
    // it. The Nix SDK is a read-only store path, so anything not declared in flake.nix
    // cannot appear — these two must name the same version.
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "dev.guttermonk.openuv"
        // 26 gives java.time natively, so :core needs no desugaring.
        minSdk = 26
        // Deliberately behind compileSdk: targetSdk is what opts the app into new runtime
        // behaviour, and none of that can be verified without a device to run it on.
        targetSdk = 35
        // Must increase every release or Android refuses the upgrade.
        versionCode = 47
        // Three components so release tags sort and compare predictably — Obtainium and
        // friends read the tag to decide whether an update exists.
        versionName = "0.13.5"
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = rootProject.file(releaseKeystore.getProperty("storeFile"))
                storePassword = releaseKeystore.getProperty("storePassword")
                keyAlias = releaseKeystore.getProperty("keyAlias")
                keyPassword = releaseKeystore.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // Null when no keystore is present, which leaves the APK unsigned rather than
            // failing the build. An unsigned APK will not install — that is the signal.
            signingConfig = signingConfigs.findByName("release")

            isMinifyEnabled = true

            // Code shrinking only. The resource shrinker is a separate decision: Glance
            // resolves its generated layouts through id tables, and verifying that nothing
            // is stripped needs a release build actually running on a device.
            isShrinkResources = false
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
    // Settings and Refresh glyphs for the app bar. The core set only; the extended
    // artifact is some thousands of vectors to pick two out of.
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.activity.compose)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.core)
}
