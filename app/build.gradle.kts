plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.wszystkoinic.sharetotext"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "io.github.wszystkoinic.sharetotext"
        minSdk = 31
        targetSdk = 37
        versionCode = 4
        versionName = "1.0.0"

        ndk {
            // -Pabi=x86_64 builds for the emulator.
            abiFilters += providers.gradleProperty("abi").getOrElse("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                // Also in debug builds: unoptimized OCR would take minutes.
                arguments += "-DCMAKE_BUILD_TYPE=Release"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        // The app speaks English only. Without this, screen readers would mix it with the translated texts of the libraries.
        localeFilters += "en"
    }

    dependenciesInfo {
        // An encrypted blob only Google can read. F-Droid rejects it.
        includeInApk = false
        includeInBundle = false
    }

    lint {
        warningsAsErrors = true
        // Only phones are supported for now, see abiFilters.
        disable += "ChromeOsAbiSupport"
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    testImplementation(libs.junit)
}
