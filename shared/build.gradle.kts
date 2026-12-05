import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

// :shared is consumed by both apps. Android and the desktop both run on the JVM, so a single
// jvm() target serves both (KGP lets Android projects consume JVM variants). All format and
// analysis logic lives in commonMain; jvmMain only supplies Deflate and file IO.
kotlin {
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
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
