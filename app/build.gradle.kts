plugins {
    id("com.android.application")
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
        }
    }
    namespace = "app.maya"
    compileSdk = 36

    defaultConfig {
        // Maya's own id, so this build installs over the Maya already on the test phone
        applicationId = "app.maya"
        minSdk = 30
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
    }

    // Phones are arm64. MAYA_EMULATOR=1 also packs x86_64, for the emulator only (native/build.sh emulator first):
    // ONNX Runtime (Grace's voice) crashes there when arm64 is translated.
    val emulator = System.getenv("MAYA_EMULATOR") == "1"
    defaultConfig {
        ndk {
            abiFilters += "arm64-v8a"
            if (emulator) abiFilters += "x86_64"
        }
    }

    // Release signing comes from environment variables (set as GitHub Actions secrets).
    // Without them, assembleRelease produces an unsigned APK.
    val keystorePath = System.getenv("MAYA_KEYSTORE")?.takeIf { it.isNotBlank() }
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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    buildFeatures {
        buildConfig = false
    }
}

// Maya: JVM unit tests for Maya's own pure logic (app/src/test), run by CI (testGithubDebugUnitTest)
android {
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // Grace, the voice inside the app, runs on it (MIT; see third_party/README.md). Pinned.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
