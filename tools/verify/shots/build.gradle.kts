// Renders the real Compose screens with made-up data to PNGs, on a desktop JVM, so the UI can be
// looked at without a phone. Run: gradle :shots:run  (pictures go to build/shots/)
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    application
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

sourceSets { main { kotlin.srcDirs("src/main/kotlin", "../../../app/src/main/kotlin/com/ailegr/trackermap/ui") } }

val composeMp = "1.5.12"
dependencies {
    implementation(project(":core"))
    implementation("org.jetbrains.compose.ui:ui:$composeMp")
    implementation("org.jetbrains.compose.foundation:foundation:$composeMp")
    implementation("org.jetbrains.compose.material3:material3:$composeMp")
    implementation("org.jetbrains.skiko:skiko-awt-runtime-linux-x64:0.7.85.4")
}
application {
    mainClass.set("ShotsKt")
}
tasks.named<JavaExec>("run") {
    args(file("../../../app/src/main/assets/intel").absolutePath, layout.buildDirectory.dir("shots").get().asFile.absolutePath)
    systemProperty("java.awt.headless", "true")
}
