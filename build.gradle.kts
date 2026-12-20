plugins {
    id("com.android.application") version "9.4.1" apply false
    // AGP 9 has Kotlin built in. Declaring the Compose compiler plugin here also aligns the Kotlin Gradle plugin
    // that built-in Kotlin uses to this version (AGP 9.0-9.5 would otherwise use 2.2.10).
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.10" apply false
}
