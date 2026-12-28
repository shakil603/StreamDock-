// Top-level build file. Plugin versions are declared here and applied in :app.
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    // Chaquopy: open-source (MIT) Python runtime for Android, published
    // on Maven Central. 16.1.0 supports AGP 8.7 / Gradle 8.9 / JDK 17.
    id("com.chaquo.python") version "16.1.0" apply false
}
