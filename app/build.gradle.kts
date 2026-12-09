plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.nissessenap.alesopor"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.nissessenap.alesopor"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    buildTypes {
        // No signingConfig: assembleRelease emits an unsigned APK. CI signs it in a separate job
        // (.github/workflows/release.yml) so the build never sees the key.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    buildFeatures { compose = true }
    bundle { language { enableSplit = false } } // in-app language picker needs all locales in the APK
}

dependencies {
    // Pinned to versions that compile against SDK 36 (newer ones need compileSdk 37).
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814") // real org.json; android.jar only has stubs on the JVM
}
