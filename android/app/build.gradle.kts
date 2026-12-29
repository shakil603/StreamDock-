import org.gradle.api.tasks.Copy

plugins {
    id("com.android.application")
}

android {
    namespace = "com.streamdock.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.streamdock.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "1.0.1"
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ""
        }
        release {
            isMinifyEnabled = false
            // The debug build is the one shared for testing; keep release unsigned
            // but buildable so it can be signed later with a real keystore.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += setOf("META-INF/*.kotlin_module")
    }

    lint {
        abortOnError = false
    }
}

/**
 * The single source of truth for the UI is design/app/index.html.
 * Copy it into the APK assets on every build so the app and the
 * browser prototype can never drift apart.
 */
val syncWebAssets by tasks.registering(Copy::class) {
    from(rootProject.file("../design/app")) {
        include("index.html")
    }
    into(layout.projectDirectory.dir("src/main/assets/www"))
}

tasks.named("preBuild") {
    dependsOn(syncWebAssets)
}
