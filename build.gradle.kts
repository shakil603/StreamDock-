// Top-level build file. Plugin versions are declared here and applied in :app.
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    // Chaquopy 15.0.1: open-source (MIT) Python runtime for Android.
    // Compatible with AGP 8.7 / Gradle 8.9 / JDK 17.
    id("com.chaquo.python") version "15.0.1" apply false
}
