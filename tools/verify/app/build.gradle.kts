// Compile-checks the Android app module without the Android SDK: Android framework classes come from
// Robolectric's android-all jar, Compose from Compose Multiplatform desktop (same androidx.compose packages),
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

val appDir = file("../../../app/src")
// gradle :app:compileKotlin            -> checks the foss build
// gradle :app:compileKotlin -Pflavor=play -> checks the Google Play build
val flavor = (findProperty("flavor") as String?) ?: "foss"
sourceSets {
    main {
        kotlin.srcDirs("$appDir/main/kotlin", "$appDir/$flavor/kotlin", "src/generated", "src/flavor-$flavor")
    }
}

val composeMp = "1.7.3"
dependencies {
    implementation(project(":core"))
    compileOnly(project(":stubs"))
    compileOnly("org.robolectric:android-all:15-robolectric-14663667-2")
    implementation(libs.kotlinx.coroutines.core)
    implementation("org.jetbrains.compose.ui:ui:$composeMp")
    implementation("org.jetbrains.compose.ui:ui-graphics:$composeMp")
    implementation("org.jetbrains.compose.foundation:foundation:$composeMp")
    implementation("org.jetbrains.compose.material3:material3:$composeMp")
    implementation("org.jetbrains.compose.material:material-icons-extended:$composeMp")
}
