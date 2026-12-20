import groovy.json.JsonSlurper

plugins {
    id("com.android.application") version "9.5.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
}

// vercel-update/version.json is the single source of the version; release.sh bumps it
val ota = JsonSlurper().parseText(providers.fileContents(layout.projectDirectory.file("vercel-update/version.json")).asText.get()) as Map<*, *>
val updateBase = providers.fileContents(layout.projectDirectory.file("vercel-update/address.txt")).asText.orElse("").get().trim()

// ./gradlew assembleRelease -PcarTest: a separate test app that also shows its videos in Android Auto while parked
val carTest = providers.gradleProperty("carTest").isPresent

// Password: environment, else the macOS Keychain. Never stored in the project.
val signingPassword: Provider<String> = providers.environmentVariable("PULSE_KS_PASS").orElse(
    providers.exec {
        commandLine("security", "find-generic-password", "-s", "PulsePlayer signing key", "-w")
        isIgnoreExitValue = true
    }.standardOutput.asText.map { it.trim() }
)

android {
    namespace = "com.pulseplayer.app"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "com.pulseplayer.app"
        minSdk = 26
        targetSdk = 35
        versionCode = (ota["versionCode"] as Number).toInt()
        versionName = ota["versionName"] as String
        // The test app must not turn itself into the normal one
        buildConfigField("String", "UPDATE_BASE", if (carTest) "\"\"" else "\"$updateBase\"")
        buildConfigField("boolean", "CAR_TEST", "$carTest")
        if (carTest) applicationIdSuffix = ".car"
        manifestPlaceholders["appName"] = if (carTest) "Pulse Player Car" else "Pulse Player"
        manifestPlaceholders["carCategory"] = if (carTest) "android.intent.category.CAR_LAUNCHER" else "android.intent.category.DEFAULT"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } // TCL is 64-bit, Vu is 32-bit
    }
    sourceSets {
        getByName("main") {
            manifest.srcFile("AndroidManifest.xml")
            kotlin.directories.add("src")
            res.directories.add("res")
            assets.directories.add("assets")
        }
    }
    signingConfigs {
        create("release") {
            storeFile = file("pulseplayer-signing.p12")
            storeType = "pkcs12"
            storePassword = signingPassword.get()
            keyAlias = "pulseplayer"
            keyPassword = signingPassword.get()
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }
    packaging { jniLibs { useLegacyPackaging = true } }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    val media3 = "1.11.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-session:$media3")
    // Do not add another FFmpeg-based library: its libavcodec.so would clash with this one.
    implementation("dev.jdtech.mpv:libmpv:1.1.0")
    implementation("androidx.core:core:1.17.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
}
