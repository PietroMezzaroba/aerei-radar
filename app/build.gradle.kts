import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.pietro.aereiradar"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.pietro.aereiradar"
        minSdk = 31
        targetSdk = 36
        versionCode = 4
        versionName = "1.3"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("nativeLibs"))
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
    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.maplibre.gl:android-sdk:12.3.1")
}
