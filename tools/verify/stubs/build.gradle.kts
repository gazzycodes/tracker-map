// Signature-only stand-ins for the few androidx classes that only exist on Google's Maven (blocked here).
plugins { alias(libs.plugins.kotlin.jvm); alias(libs.plugins.kotlin.compose) }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
dependencies {
    compileOnly("org.robolectric:android-all:15-robolectric-14663667-2")
    compileOnly("org.jetbrains.compose.runtime:runtime:1.7.3")
    compileOnly("org.jetbrains.compose.ui:ui-graphics:1.7.3")
    compileOnly("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
}
