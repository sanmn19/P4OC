import java.util.Properties
import io.gitlab.arturbosch.detekt.Detekt

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.detekt)
}

val localProperties = Properties().apply {
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        load(localPropertiesFile.inputStream())
    }
}

android {
    namespace = "dev.blazelight.p4oc"
    compileSdk = 36

    signingConfigs {
        create("release") {
            val storeFilePath = localProperties.getProperty("RELEASE_STORE_FILE")
            if (storeFilePath != null) {
                storeFile = file(storeFilePath)
                storePassword = localProperties.getProperty("RELEASE_STORE_PASSWORD")
                keyAlias = localProperties.getProperty("RELEASE_KEY_ALIAS")
                keyPassword = localProperties.getProperty("RELEASE_KEY_PASSWORD")
            }
        }
    }

    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "dev.blazelight.p4oc"
        minSdk = 26
        targetSdk = 36
        versionCode = 23
        versionName = "0.17.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // whisper.cpp is only shipped for 64-bit ARM (phones and the arm64 emulator).
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_shared")
                cppFlags += listOf("-O3", "-fno-finite-math-only")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("githubRelease") {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            matchingFallbacks += "release"
        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
            excludes += setOf("**/libtermux.so")
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // Core Android
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)

    // Compose BOM
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation("androidx.compose.foundation:foundation") // For HorizontalPager

    // Navigation
    implementation(libs.androidx.navigation.compose)

    // ViewModel + Lifecycle
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)

    // Networking - OkHttp + Retrofit
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.retrofit)
    implementation(libs.retrofit.serialization)

    // SSE (Server-Sent Events)
    implementation(libs.eventsource)

    // Serialization
    implementation(files("libs/sherpa-onnx-2.0.3.aar"))
    // Moonshine Voice; repackaged with a renamed ONNX Runtime (see app/libs/README.md) so it
    // can coexist with sherpa-onnx in one APK.
    implementation(files("libs/moonshine-voice-0.1.6.aar"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.datetime)

    // Diff parsing
    implementation(libs.java.diff.utils)

    // Sora Editor (LGPL-2.1; used unmodified through public APIs only)
    implementation(libs.sora.editor)
    implementation(libs.sora.editor.language.textmate)

    // DataStore Preferences
    implementation(libs.datastore.preferences)

    // Encrypted storage
    implementation(libs.security.crypto)

    // Dependency Injection - Koin (no codegen, works with AGP 9 + Kotlin 2.3)
    implementation(libs.koin.android)
    implementation(libs.koin.compose)
    implementation(libs.koin.compose.navigation)

    // Markdown Rendering - mikepenz multiplatform-markdown-renderer
    // Native Compose markdown with syntax highlighting, tables, streaming support
    implementation(libs.markdown.renderer.android)
    implementation(libs.markdown.renderer.m3)
    implementation(libs.markdown.renderer.code)

    // Image Loading
    implementation(libs.coil.compose)

    // Splash Screen
    implementation(libs.splashscreen)

    // Terminal Emulator (Termux)
    implementation(libs.termux.view)
    implementation(libs.termux.emulator)
    implementation(libs.concurrent.futures)

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.mockk)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.espresso)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    detektPlugins(libs.detekt.formatting)
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("detekt.yml"))
    baseline = file("detekt-baseline.xml")
    source.setFrom(
        files(
            "src/main/java",
            "src/test/java",
            "src/androidTest/java",
        )
    )
}

tasks.withType<Detekt>().configureEach {
    jvmTarget = "17"
    reports {
        html.required.set(true)
        xml.required.set(true)
        txt.required.set(true)
        sarif.required.set(true)
    }
}


// Record every successful minified release build with the version, branch, commit and APK hash.
// Capture project values during configuration so the doLast action stays configuration-cache safe.
val recordedVersionName = android.defaultConfig.versionName ?: "unknown"
val recordedVersionCode = android.defaultConfig.versionCode ?: 0
val recordedScript = rootProject.file("scripts/record-build-info.sh")
val recordedBuildDir = layout.buildDirectory
tasks.matching { it.name == "assembleRelease" || it.name == "assembleGithubRelease" }.configureEach {
    notCompatibleWithConfigurationCache("Writes build-info.md with the final APK hash")
    val taskName = name
    doLast {
        val variant = if (taskName == "assembleGithubRelease") "githubRelease" else "release"
        val apk = recordedBuildDir.file("outputs/apk/$variant/app-$variant.apk").get().asFile
        if (apk.isFile && recordedScript.isFile) {
            ProcessBuilder(
                "bash",
                recordedScript.absolutePath,
                recordedVersionName,
                recordedVersionCode.toString(),
                apk.absolutePath,
            ).inheritIO().start().waitFor()
        }
    }
}
