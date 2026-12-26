plugins {
    id("com.android.application")
}

android {
    namespace = "com.screenlens.v2"
    compileSdk = 37
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.screenlens.v2"
        minSdk = 30
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.1"

        ndk {
            abiFilters += "arm64-v8a"
        }

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_static",
                    "-DWITH_MKL=OFF",
                    "-DWITH_OPENBLAS=OFF",
                    "-DWITH_RUY=ON",
                    "-DWITH_CUDA=OFF",
                    "-DWITH_DNNL=OFF",
                    "-DWITH_ACCELERATE=OFF",
                    "-DOPENMP_RUNTIME=NONE",
                    "-DENABLE_CPU_DISPATCH=ON",
                    "-DBUILD_CLI=OFF",
                    "-DBUILD_TESTS=OFF",
                    "-DBUILD_SHARED_LIBS=OFF",
                )
                cppFlags += listOf("-std=c++17", "-O3", "-fexceptions", "-frtti")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    androidResources {
        noCompress += listOf("bin", "spm", "txt", "json")
        if (project.hasProperty("excludePacks")) {
            ignoreAssetsPatterns.add("packs")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

dependencies {
    implementation("androidx.annotation:annotation:1.9.1")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation("com.google.mlkit:text-recognition-japanese:16.0.1")
    implementation("com.google.mlkit:language-id:17.0.6")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
