plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.plugin.compose")
}

android {
  namespace = "de.plauderki"
  compileSdk { version = release(37) { minorApiLevel = 0 } }
  defaultConfig {
    applicationId = "de.plauderki.app"
    minSdk = 30
    targetSdk = 36
    versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
    versionName = "1.$versionCode"
    // x86_64 is only there so that the very same APK can be tested in the emulator.
    ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    externalNativeBuild {
      cmake {
        // One library per processor generation; llama.cpp picks the fastest one at start.
        arguments += listOf(
          "-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_shared", "-DBUILD_SHARED_LIBS=ON", "-DGGML_NATIVE=OFF", "-DGGML_BACKEND_DL=ON",
          "-DGGML_CPU_ALL_VARIANTS=ON", "-DGGML_OPENMP=OFF", "-DGGML_LLAMAFILE=OFF", "-DLLAMA_OPENSSL=OFF",
          "-DLLAMA_BUILD_COMMON=ON", "-DLLAMA_BUILD_APP=OFF", "-DLLAMA_BUILD_TESTS=OFF", "-DLLAMA_BUILD_TOOLS=OFF",
          "-DLLAMA_BUILD_EXAMPLES=OFF", "-DLLAMA_BUILD_SERVER=OFF", "-DLLAMA_BUILD_UI=OFF"
        )
      }
    }
  }
  signingConfigs {
    create("fest") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }
  buildTypes { debug { signingConfig = signingConfigs.getByName("fest") } }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  ndkVersion = "29.0.14206865"
  externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.31.6" } }
  buildFeatures { compose = true; aidl = true; buildConfig = true }
  packaging { jniLibs { useLegacyPackaging = true } }
}

dependencies {
  implementation(platform("androidx.compose:compose-bom:2026.06.01"))
  implementation("androidx.compose.ui:ui")
  implementation("androidx.compose.material3:material3")
  implementation("androidx.compose.material:material-icons-core")
  implementation("androidx.activity:activity-compose:1.10.1")
  implementation("androidx.core:core-ktx:1.16.0")
  implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
  implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
  // Stay on 1.13.x: 2.x removed espeak-ng, which the voice needs.
  implementation("com.k2fsa.sherpa.onnx:sherpa-onnx-static-link-onnxruntime:1.13.8@aar")
  testImplementation("junit:junit:4.13.2")
  testImplementation("org.json:json:20240303")
}
