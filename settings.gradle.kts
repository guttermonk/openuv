pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "uvwidget"

include(":core")

// :app applies the Android Gradle Plugin, which hard-fails at *configuration* time when no
// SDK is visible — that failure would take `:core:test` down with it. The whole point of
// keeping the forecast math in :core is that it tests on a bare JVM, so only wire up :app
// when an SDK actually exists. `nix develop` provides one; `nix develop .#core` does not.
val androidSdkDir: String? =
    System.getenv("ANDROID_HOME")
        ?: System.getenv("ANDROID_SDK_ROOT")
        ?: file("local.properties")
            .takeIf { it.exists() }
            ?.let { props ->
                java.util.Properties()
                    .apply { props.inputStream().use(::load) }
                    .getProperty("sdk.dir")
            }

if (androidSdkDir != null) {
    include(":app")
} else {
    logger.lifecycle(
        "No Android SDK found (ANDROID_HOME / ANDROID_SDK_ROOT / local.properties) — " +
            "configuring :core only. Run `nix develop` for the full build.",
    )
}
