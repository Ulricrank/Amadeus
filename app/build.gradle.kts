import org.gradle.api.JavaVersion

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

val updateId = providers.gradleProperty("updateId").orElse("com.amadeus.kurisu.online").get()
require(updateId in setOf("com.amadeus.kurisu.online", "com.amadeus.kurisu.online.debug"))

android {
    namespace = "com.amadeus.kurisu"
    compileSdk = 35

    testBuildType = "preview"

    defaultConfig {
        applicationId = "com.amadeus.kurisu.online"
        minSdk = 29
        targetSdk = 35
        versionCode = providers.gradleProperty("updateCode").orElse("1").get().toInt()
        versionName = "0.1-online"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        ndk {
            abiFilters += if (project.providers.gradleProperty("emulatorTests").isPresent) "x86_64" else "arm64-v8a"
        }
    }

    signingConfigs {
        // Release signing config — provide keystore via local.properties or CI secrets
        // create("release") { ... }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isDebuggable = true
            applicationIdSuffix = ".debug"
        }
        create("update") {
            isDebuggable = false
            isMinifyEnabled = false
            if (updateId.endsWith(".debug")) applicationIdSuffix = ".debug"
            matchingFallbacks += listOf("release")
        }
        create("preview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".preview3"
            versionNameSuffix = "-preview"
            matchingFallbacks += listOf("debug")
        }
    }


    if (updateId.endsWith(".debug")) {
        sourceSets.getByName("update").res.srcDir("src/debug/res")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi"
        )
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }


    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        jniLibs {
            // Ensure zero duplicate native lib conflicts across SQLCipher and Sherpa-ONNX
            pickFirsts += "**/libsqlcipher.so"
            pickFirsts += "**/libsherpa-onnx-jni.so"
            pickFirsts += "**/libc++_shared.so"
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation(libs.junit)
    // ── AndroidX Core ──────────────────────────────────────────────────────
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.splashscreen)

    // ── Compose BOM (pins all compose artifact versions) ──────────────────
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    // ── Lifecycle ──────────────────────────────────────────────────────────
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.service)

    // ── Navigation ─────────────────────────────────────────────────────────
    implementation(libs.navigation.compose)

    // ── Hilt DI ────────────────────────────────────────────────────────────
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)

    // ── Room (encrypted via SQLCipher) ─────────────────────────────────────
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.sqlcipher.android)
    implementation(libs.sqlite.android)

    // ── Coroutines ─────────────────────────────────────────────────────────
    implementation(libs.coroutines.core)
    implementation(libs.coroutines.android)

    // ── DataStore Preferences ──────────────────────────────────────────────
    implementation(libs.datastore.preferences)

    // ── Biometric ──────────────────────────────────────────────────────────
    implementation(libs.biometric)

    // ── Accompanist ────────────────────────────────────────────────────────
    implementation(libs.accompanist.permissions)
    implementation(libs.accompanist.systemuicontroller)

    // ── Utilities ─────────────────────────────────────────────────────────
    implementation(libs.timber)
    implementation(libs.coil.compose)

    // ── Local ONNX TTS Runtime (JitPack remote AAR — zero binary bloat in repo) ──
    implementation(libs.sherpa.onnx.android)

    // ── Testing ────────────────────────────────────────────────────────────
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.mockk)
    testImplementation("org.json:json:20231013")
}
