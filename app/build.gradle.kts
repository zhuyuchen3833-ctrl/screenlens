import java.util.Properties

// Top-level build file. Versions pinned to what the Aliyun mirrors actually serve.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing is read from a properties file that is NOT in the repository, so no keystore or
// password is ever committed. When the file is absent the release build is simply unsigned, which
// keeps a fresh clone buildable.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "com.screenlens"
    // Compose 1.12.x (BOM 2026.09.00) declares that consumers must compile against API 37+.
    // targetSdk stays 36 so runtime behaviour targets the reference device's actual API level.
    compileSdk = 37

    defaultConfig {
        applicationId = "com.screenlens"
        // 30, not 26. The only working capture path is AccessibilityService.takeScreenshot, which
        // needs API 30, and MediaProjection is an explicit not-implemented stub. Declaring 26 would
        // let the app install on devices where it can never read anything.
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        // ONNX Runtime ships native libraries for every ABI, which would add tens of megabytes for
        // architectures this app will never run on. The reference device is arm64-v8a and that is
        // what v1 targets, so the rest are excluded.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    /**
     * The bundled model packs are stored, not deflated.
     *
     * They are copied out of the APK on first launch, and deflating a 238 MB tensor file would cost
     * time on every install for almost no size saving - int8 weights do not compress.
     */
    androidResources {
        // "json" matters as much as the rest: the sizes of compressed assets cannot be read with
        // openFd, and forgetting it made vocab.json silently go missing from every unpacked pack.
        noCompress += listOf("onnx", "spm", "tsv", "json")
    }

    signingConfigs {
        if (keystoreProperties.isNotEmpty()) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildFeatures {
        compose = true
        // The debug entry point is guarded on BuildConfig.DEBUG.
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release {
            // R8 matters for two reasons here, not one:
            //  1. without it the debug-only entry point stays in the APK. The BuildConfig.DEBUG
            //     guard makes it unreachable, but unreachable code is still shipped unless it is
            //     shrunk away - verified by finding the hook's string in both APKs.
            //  2. it removes a large amount of unused code and resources from a 50 MB-plus build.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (keystoreProperties.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")

    // ML Kit Text Recognition v2, bundled Chinese model (it also recognises Latin).
    // "Bundled" means the model ships in the APK: no downloadModel() call and no network at
    // recognition time. This is a Google dependency - see docs/DECISIONS.md D13 and D24. It is the
    // "preferred engine" half of the hybrid; the mandatory non-Google floor (RapidOcrEngine) is
    // still a stub.
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")

    // A separate model, because the Chinese one reads kana badly.
    //
    // Running the Chinese recogniser over a Japanese web page produced strings like
    // "Cw\一ンリ衣亦4L日生压CUC以下ソ-人" - the kanji were close enough to guess at and the kana were
    // not. Everything above OCR then did the right thing with nonsense: correct routing, correct
    // pack, correct placement. 2.6 MB, bundled, and only run when the first pass shows kana.
    implementation("com.google.mlkit:text-recognition-japanese:16.0.1")

    // Telling Chinese from Japanese.
    //
    // Script counting cannot: the two share Han characters, and both ways of guessing are wrong in a
    // way the user sees. This is a statistical model, on-device, and the model ships inside the AAR -
    // so it works with the radio off.
    //
    // It is only safe because LanguageIdentifier refuses to wait on the main thread: its callbacks are
    // delivered there, so waiting there is waiting on itself. That guard is what makes this usable,
    // and it must not be removed. See docs/DECISIONS.md D39.
    implementation("com.google.mlkit:language-id:17.0.6")

    // Offline translation inference. The models themselves are NOT shipped in the APK - they are
    // downloaded as packs (see ModelPackManager), which is what the brief requires.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.30.0")

    // Walking a folder the user picked through the system file picker.
    implementation("androidx.documentfile:documentfile:1.1.0")

    // Walking a folder the user picked through the system file picker.
    implementation("androidx.documentfile:documentfile:1.1.0")
}
