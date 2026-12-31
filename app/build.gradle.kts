plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.tiritibambix.sharesonic"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.tiritibambix.sharesonic"
        minSdk = 26
        targetSdk = 35
        // CI overrides these via -PversionCode=<run number> -PversionName=<tag> on
        // tagged release builds, so the APK's actual version always matches the tag
        // it was built from. The literals below are only the local/debug fallback.
        versionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
        versionName = project.findProperty("versionName") as String? ?: "0.1.0"
    }

    signingConfigs {
        // Fixed debug key, committed on purpose: without it every CI runner makes its own,
        // and an artifact can't be installed over the previous one. Not a secret (standard
        // Android debug credentials); releases are signed with the private key below.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storeType = "pkcs12"
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            storeFile = file("release.keystore")
            storePassword = System.getenv("STORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    // APK file naming:
    //  • release builds (tags) → "sharesonic-v<versionName>.apk", versionName from the tag.
    //  • every other build      → "sharesonic-artifact-<run>.apk", where <run> is the CI run
    //    number (passed as -PartifactRun) or "local" for local builds. This keeps each debug
    //    artifact distinct — otherwise, since debug builds never receive a -PversionName, they
    //    all fell back to the 0.1.0 literal and were forever named "sharesonic-v0.1.0.apk".
    val artifactRun = (project.findProperty("artifactRun") as String?) ?: "local"
    applicationVariants.all {
        val isRelease = buildType.name == "release"
        outputs.all {
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl)
                .outputFileName =
                    if (isRelease) "sharesonic-v${versionName}.apk"
                    else "sharesonic-artifact-${artifactRun}.apk"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.okhttp.logging)
    implementation(libs.gson)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)
    implementation(libs.coil.compose)
    implementation(libs.androidx.palette)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    // QR code for share links on Android TV (no share target / browser there)
    implementation(libs.zxing.core)
    debugImplementation(libs.androidx.ui.tooling)
}