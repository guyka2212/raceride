plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.raceride.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.raceride.app"
        minSdk = 26
        targetSdk = 37
        // gradle.properties raceride.version, e.g. 1.2.3 -> versionCode 10203
        val appVersion = providers.gradleProperty("raceride.version").get()
        versionName = appVersion
        versionCode = appVersion.split('.').map(String::toInt).let { (a, b, c) -> a * 10000 + b * 100 + c }
    }

    // Release signing key, from Gradle properties or environment variables (CI sets the latter from
    // repository secrets). Without a keystore the release APK is built unsigned.
    fun signingValue(name: String) =
        providers.gradleProperty("raceride.signing.$name").orElse(providers.environmentVariable("ANDROID_${name.uppercase()}")).orNull
    val keystorePath = signingValue("keystore")
    signingConfigs {
        if (keystorePath != null) create("release") {
            storeFile = file(keystorePath)
            storePassword = signingValue("keystore_password")
            keyAlias = signingValue("key_alias")
            keyPassword = signingValue("key_password")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    // Debug builds bundle the sample files so the ride simulator can replay them.
    sourceSets {
        getByName("debug") { assets.directories.add(rootProject.file("testdata").path) }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Ktor (the sync server) ships JVM metadata files Android does not need.
    packaging {
        resources.excludes += setOf("META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties", "META-INF/DEPENDENCIES")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":shared"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)
    implementation(libs.kotlinx.coroutines.core)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
}
