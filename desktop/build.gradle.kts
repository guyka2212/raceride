import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.mp)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}
java { targetCompatibility = JavaVersion.VERSION_17; sourceCompatibility = JavaVersion.VERSION_17 }

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.foundation)
    implementation(libs.compose.material.icons.core)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test"))
}

compose.desktop {
    application {
        mainClass = "com.raceride.desktop.MainKt"
        nativeDistributions {
            // Installers and file association are completed in Phase 6.
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "RaceRide"
            packageVersion = "0.1.0"
        }
    }
}

// Relative paths in --args (e.g. testdata/karting_3min.rrdf) resolve from the project root.
tasks.withType<JavaExec>().configureEach {
    workingDir = rootDir
    // ./gradlew :desktop:run -Praceride.dir=/tmp/rr  -> isolated settings, cache and library (for testing)
    providers.gradleProperty("raceride.dir").orNull?.let { systemProperty("raceride.dir", it) }
}
