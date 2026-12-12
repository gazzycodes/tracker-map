// A JVM-only build used to compile and test what can be checked without the Android SDK:
// the core module, the Android framework code (against Robolectric's android-all jar) and the Compose UI
// (against Compose Multiplatform desktop, which shares the androidx.compose packages).
// Run from this folder:
//   gradle :core:test                          unit tests
//   gradle :app:compileKotlin [-Pflavor=play]   compile-check the Android app
//   gradle :shots:run                          render the UI to PNGs in shots/build/shots
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
    versionCatalogs {
        create("libs") { from(files("../../gradle/libs.versions.toml")) }
    }
}
rootProject.name = "trackermap-verify"
include(":core")
project(":core").projectDir = file("../../core")
include(":app", ":stubs", ":shots")
