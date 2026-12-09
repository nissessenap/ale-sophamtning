plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val appVersion = "0.1.1" // x-release-please-version
// Derived so a release can't forget to bump it: 1.2.3 -> 10203.
val appVersionCode = appVersion.split(".").map(String::toInt).let { (major, minor, patch) ->
    require(minor < 100 && patch < 100) { "minor and patch must be < 100: $appVersion" }
    major * 10000 + minor * 100 + patch
}

android {
    namespace = "io.github.nissessenap.alesopor"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.nissessenap.alesopor"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersion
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
    // F-Droid rejects the Google-encrypted dependency blob AGP embeds in the signing block.
    dependenciesInfo { includeInApk = false; includeInBundle = false }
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
