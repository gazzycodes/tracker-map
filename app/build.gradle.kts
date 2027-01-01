plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.urujlabs.trackermap"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.urujlabs.trackermap"
        // Android 10: the first version that tells a VPN which app owns a connection.
        minSdk = 29
        targetSdk = 35
        // Cloud builds number themselves, so the phone sees each one as a newer version.
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "0.1.$build"
        // End-to-end tests (app/src/androidTest) run on emulators in the cloud: see .github/workflows/e2e.yml.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Two builds from one codebase:
    //  foss  - GitHub / F-Droid: every feature, including blocking trackers inside apps.
    //  play  - Google Play: monitoring plus whole-app blocking only (Play's VPN and ad policies).
    flavorDimensions += "store"
    productFlavors {
        create("foss") {
            dimension = "store"
            buildConfigField("boolean", "FULL_BLOCKING", "true")
            buildConfigField("String", "STORE", "\"foss\"")
        }
        create("play") {
            dimension = "store"
            buildConfigField("boolean", "FULL_BLOCKING", "false")
            buildConfigField("String", "STORE", "\"play\"")
        }
    }

    signingConfigs {
        getByName("debug") {
            // The cloud build (.github/workflows/build-apk.yml) passes a fixed debug key, so each
            // new build installs over the last one. Locally the usual ~/.android key is used.
            System.getenv("TRACKER_MAP_DEBUG_KEYSTORE")?.let { storeFile = file(it) }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // The builds on GitHub are this type. They carry the plain ID, so a later store build can be the same app.
        debug { }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    androidResources {
        // The offline data files are memory-mapped after the first copy; don't compress twice.
        noCompress += listOf("bin")
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.junit)
}
