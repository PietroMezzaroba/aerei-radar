import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The upload key for Google Play stays outside the project; without it the release build is simply left unsigned.
val signing = Properties().apply {
    File(System.getProperty("user.home"), ".config/officina-icaro/firma.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.pietro.aereiradar"
    compileSdk { version = release(37) }
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.pietro.aereiradar"
        minSdk = 31
        targetSdk = 36
        versionCode = 6
        versionName = "2.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    if (!signing.isEmpty) signingConfigs.create("play") {
        storeFile = file(signing.getProperty("storeFile"))
        storePassword = signing.getProperty("storePassword")
        keyAlias = signing.getProperty("keyAlias")
        keyPassword = signing.getProperty("keyPassword")
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("play")
        }
        // -PaereiFoto: a separate copy for the store screenshots, so the installed app and its location stay out of them
        debug { if (providers.gradleProperty("aereiFoto").isPresent) applicationIdSuffix = ".foto" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
    sourceSets["main"].jniLibs.directories.add(layout.buildDirectory.dir("nativeLibs").get().asFile.path)
}

// The native receiver is built with the system CMake and make: the SDK's own CMake/Ninja are not installed.
val sdkDir: String = Properties().apply { rootProject.file("local.properties").inputStream().use { load(it) } }.getProperty("sdk.dir")
val buildNative by tasks.registering(Exec::class) {
    val work = layout.buildDirectory.dir("native").get().asFile
    val libs = layout.buildDirectory.dir("nativeLibs/arm64-v8a").get().asFile
    inputs.dir("src/main/cpp")
    outputs.dir(libs)
    val ndk = "$sdkDir/ndk/27.2.12479018"
    val cmake = listOf("/opt/homebrew/bin/cmake", "/usr/local/bin/cmake", "/usr/bin/cmake").first { File(it).exists() }
    commandLine("sh", "-c", """
        set -e
        "$cmake" -Wno-deprecated -S "${file("src/main/cpp")}" -B "$work" -G "Unix Makefiles" \
          -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
          -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-31 -DCMAKE_BUILD_TYPE=Release
        "$cmake" --build "$work" -j4
        mkdir -p "$libs" && cp "$work/libaereiradar.so" "$libs/"
    """.trimIndent())
}
tasks.named("preBuild") { dependsOn(buildNative) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.graphics:graphics-shapes:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.maplibre.gl:android-sdk:12.3.1")
}
