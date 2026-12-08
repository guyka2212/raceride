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
    implementation(libs.jmdns)
    implementation(libs.jna.platform) // Windows dark title bar (DwmSetWindowAttribute)
    testImplementation(kotlin("test"))
    // Compose UI tests click buttons in an off-screen window (no real mouse or keyboard).
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.uiTest)
}

val appVersion = providers.gradleProperty("raceride.version").get()
val icons = layout.projectDirectory.dir("packaging/icons")

compose.desktop {
    application {
        mainClass = "com.raceride.desktop.MainKt"
        // Packaging needs a full JDK 17+ with jpackage (Android Studio's JBR has none):
        // ./gradlew :desktop:packageMsi -Praceride.packagingJdk="C:/path/to/jdk-21". Default: the JDK running Gradle.
        providers.gradleProperty("raceride.packagingJdk").orNull?.let { javaHome = it }
        jvmArgs += listOf("-Draceride.version=$appVersion", "-Dsun.java2d.uiScale.enabled=true")
        // No shrinking: the app is small next to the bundled runtime, and ProGuard trips over Ktor/JNA reflection.
        buildTypes.release.proguard { isEnabled.set(false) }
        nativeDistributions {
            // Windows: .msi and .exe (WiX, downloaded by the Compose plugin). Linux: .deb and .rpm (jpackage on
            // a Linux machine); AppImage = the app folder, wrapped into a .AppImage by packaging/linux/build-appimage.sh.
            // Arch Linux: packaging/arch/PKGBUILD repackages the Linux app folder. CI builds all of them.
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb, TargetFormat.Rpm, TargetFormat.AppImage)
            packageName = "RaceRide"
            packageVersion = appVersion
            description = "Karting and dirt bike data logger: session library, replay and analysis"
            vendor = "RaceRide"
            copyright = "RaceRide contributors"
            // From :desktop:suggestRuntimeModules, plus jdk.crypto.ec (HTTPS map tiles) and java.naming (jmDNS).
            modules("java.instrument", "java.management", "java.net.http", "jdk.unsupported", "jdk.crypto.ec", "java.naming")

            // Double-clicking a .rrdf file opens it in RaceRide (the path arrives as the first argument).
            fileAssociation(
                mimeType = "application/x-raceride-rrdf", extension = "rrdf", description = "RaceRide session",
                linuxIconFile = icons.file("rrdf-file.png").asFile, windowsIconFile = icons.file("rrdf-file.ico").asFile,
            )
            windows {
                iconFile.set(icons.file("raceride.ico"))
                menuGroup = "RaceRide"
                shortcut = true
                dirChooser = true
                perUserInstall = true // no admin rights needed
                // Never change: lets a newer MSI replace an installed older version.
                upgradeUuid = "5d2f6a3e-8f1b-4c7a-9b0e-2c4d6e8f1a3b"
            }
            linux {
                iconFile.set(icons.file("raceride.png"))
                packageName = "raceride"
                debMaintainer = "RaceRide <packaging@raceride.invalid>"
                menuGroup = "Utility"
                appCategory = "utils"
                rpmLicenseType = "Proprietary"
                shortcut = true
            }
        }
    }
}

// Relative paths in --args (e.g. testdata/karting_3min.rrdf) resolve from the project root.
tasks.withType<JavaExec>().configureEach {
    workingDir = rootDir
    // ./gradlew :desktop:run -Praceride.dir=/tmp/rr  -> isolated settings, cache and library (for testing)
    providers.gradleProperty("raceride.dir").orNull?.let { systemProperty("raceride.dir", it) }
}

// A fake phone for testing the sync UI without an Android device: serves /testdata over the real
// sync protocol, advertises itself on the network, and prints the pairing code.
// ./gradlew :desktop:fakePhone            options: -PfakePhone="--allow-delete --forget"
tasks.register<JavaExec>("fakePhone") {
    group = "raceride"
    description = "Runs a fake phone sync server that serves /testdata"
    val test = sourceSets["test"]
    classpath(test.runtimeClasspath)
    mainClass.set("com.raceride.desktop.devtools.FakePhoneKt")
    args(rootProject.file("testdata").absolutePath)
    providers.gradleProperty("fakePhone").orNull?.split(' ')?.filter { it.isNotBlank() }?.let { args(it) }
    standardInput = System.`in`
}

tasks.named<Test>("test") {
    systemProperty("rrdf.testdata", rootProject.file("testdata").absolutePath)
}
