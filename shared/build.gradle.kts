import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

// :shared is consumed by both apps. Android and the desktop both run on the JVM, so a single
// jvm() target serves both (KGP lets Android projects consume JVM variants). All format and
// analysis logic lives in commonMain; jvmMain supplies Deflate, file IO and the sync protocol
// (crypto + the phone's HTTP server), which need java.* APIs.
kotlin {
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.serialization.json)
        }
        // The phone's sync server lives here (not in :android) so the desktop tests and the
        // fake-phone dev tool run exactly the code the phone runs.
        jvmMain.dependencies {
            implementation(libs.ktor.server.cio)
            api(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            implementation(libs.bouncycastle) // reference SRP-6a implementation for interop tests only
        }
    }
}

tasks.withType<JavaCompile>().configureEach { options.release.set(17) }

tasks.named<Test>("jvmTest") {
    systemProperty("rrdf.testdata", rootProject.file("testdata").absolutePath)
}

// Regenerates the committed sample files in /testdata from the deterministic simulator.
tasks.register<JavaExec>("generateTestData") {
    group = "rrdf"
    description = "Writes sample .rrdf files into /testdata"
    val jvmCompilation = kotlin.jvm().compilations.getByName("main")
    classpath(jvmCompilation.output.allOutputs, jvmCompilation.runtimeDependencyFiles)
    mainClass.set("com.raceride.shared.sim.TestDataGeneratorKt")
    args(rootProject.file("testdata").absolutePath)
}

// ./gradlew :shared:inspect --args="testdata/karting_3min.rrdf"
tasks.register<JavaExec>("inspect") {
    group = "rrdf"
    description = "Prints the contents of .rrdf files"
    val jvmCompilation = kotlin.jvm().compilations.getByName("main")
    classpath(jvmCompilation.output.allOutputs, jvmCompilation.runtimeDependencyFiles)
    mainClass.set("com.raceride.shared.tools.InspectKt")
    workingDir = rootProject.projectDir
}
