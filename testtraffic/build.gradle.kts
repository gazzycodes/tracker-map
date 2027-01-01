// A tiny helper app used only by the end-to-end tests on emulators: it makes network requests
// on command (so the tests have a real, separate app to watch and block) and can start a VPN of
// its own (to test what happens when another VPN takes over). It is never shipped.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.urujlabs.trackermap.testtraffic"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.urujlabs.trackermap.testtraffic"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
