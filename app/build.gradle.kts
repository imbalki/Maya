plugins {
    id("com.android.application")
    // Kotlin comes built in with AGP 9; this adds the Compose compiler (same version as Kotlin, see the root file)
    id("org.jetbrains.kotlin.plugin.compose")
}

// Version lives in BuildInfo.java so the Gradle and on-device (build.sh) builds always agree.
val buildInfo = file("src/main/java/app/maya/BuildInfo.java").readText()
val appVersionName = Regex("""VERSION = "([^"]+)"""").find(buildInfo)!!.groupValues[1]
val appVersionCode = Regex("""VERSION_CODE = (\d+)""").find(buildInfo)!!.groupValues[1].toInt()

android {
    // proot for the built-in Linux ships as native libraries and must be extracted to disk to run
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // Maya is arm64 only (native/build.sh): libraries that come with dependencies for other ABIs stay out
            excludes += listOf("lib/x86/**", "lib/x86_64/**", "lib/armeabi-v7a/**")
        }
    }
    namespace = "app.maya"
    // 37.1: the Compose libraries in BOM 2026.12 (Compose 1.13) need it; the app still targets 36
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "app.maya"
        minSdk = 30
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
    }

    // Release signing comes from environment variables (set as GitHub Actions secrets).
    // Without them, assembleRelease produces an unsigned APK.
    val keystorePath = System.getenv("MAYA_KEYSTORE")
    signingConfigs {
        // Test builds: one fixed debug key kept in the repo (app/maya-debug.keystore, standard Android debug values),
        // so every CI debug APK installs over the last one with `adb install -r`. Public: never use it for releases.
        getByName("debug") {
            storeFile = file("maya-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("MAYA_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MAYA_KEY_ALIAS") ?: "maya"
                keyPassword = System.getenv("MAYA_KEY_PASSWORD") ?: System.getenv("MAYA_KEYSTORE_PASSWORD")
            }
        }
    }

    // github: the release on GitHub, which updates itself from GitHub releases.
    // fdroid: built and signed by F-Droid from this source; the same app without the self-updater (F-Droid updates it).
    flavorDimensions += "store"
    productFlavors {
        create("github") { dimension = "store" }
        create("fdroid") { dimension = "store" }
    }

    // No Google-only dependency blob and no git details in the APK: F-Droid requires the first, and both keep the
    // fdroid APK the same whoever builds it (F-Droid's reproducible build compares its APK with the one on GitHub).
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            vcsInfo.include = false
            if (keystorePath != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    // the formula engine (JLaTeXMath), kept as source under third_party/ (see third_party/README.md)
    sourceSets {
        getByName("main") {
            java.srcDir("../third_party/jlatexmath/java")
        }
    }

    // Java 17 for both Java and Kotlin: Compose and AndroidX libraries are built for newer JVM targets than 8, and
    // Kotlin's jvmTarget follows targetCompatibility. The existing Java sources compile unchanged at 17.
    // (build.sh, the on-device build, still compiles Java only with --release 8 and has no Kotlin or Compose.)
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = false
        compose = true
    }

    // SM-1: "Fewer checks while testing" is on in the app by default; the JVM tests run with it off (the strict rules
    // they were written for) unless a test turns it on itself (SafetyModeTest)
    testOptions {
        unitTests.all { it.systemProperty("maya.fewerChecks", "false") }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.13.0")

    // LM-4: Google's LiteRT-LM for .litertlm models (Gemma 4). 0.21.0's AAR says minSdkVersion 24, so Android 11 is fine
    // (read from Google Maven by the litert-lm-probe CI job, 2026-12-20).
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")

    // JVM unit tests (src/test): pure Kotlin logic such as the model fit tiers
    testImplementation("junit:junit:4.13.2")
    // the real org.json for JVM tests (android.jar has only stubs): catalogue and model-list parsing (LM-1, LM-6)
    testImplementation("org.json:json:20240303")
}
