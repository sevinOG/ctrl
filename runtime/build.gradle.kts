plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

val llamaVulkan = (findProperty("ctrl.llama.vulkan") as String?)?.toBoolean() ?: true
val llamaOpencl = (findProperty("ctrl.llama.opencl") as String?)?.toBoolean() ?: false
val sdkRoot = System.getenv("ANDROID_NDK_ROOT")?.let { file(it).parentFile?.absolutePath }
    ?: System.getenv("ANDROID_HOME")
    ?: System.getenv("ANDROID_SDK_ROOT")
    ?: rootProject.file("local.properties").takeIf { it.exists() }?.readLines()
        ?.firstOrNull { it.startsWith("sdk.dir=") }
        ?.substringAfter("=")
        ?.replace("\\:", ":")
        ?.replace("\\\\", "\\")
val ndkDir = System.getenv("ANDROID_NDK_ROOT")
    ?: sdkRoot?.let { "$it/ndk/27.2.12479018" }
    ?: ""
val glslc = "$ndkDir/shader-tools/linux-x86_64/glslc"
val ninja = sdkRoot?.let { file("$it/cmake/3.22.1/bin/ninja") }?.takeIf { it.isFile }?.absolutePath

android {
    namespace = "dev.sevin.ctrl.runtime"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        minSdk = 28
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                arguments += buildList {
                    add("-DANDROID_STL=c++_shared")
                    add("-DCTRL_LLAMA_VULKAN=${if (llamaVulkan) "ON" else "OFF"}")
                    add("-DCTRL_LLAMA_OPENCL=${if (llamaOpencl) "ON" else "OFF"}")
                    add("-DVulkan_GLSLC_EXECUTABLE=$glslc")
                    if (ninja != null) add("-DCMAKE_MAKE_PROGRAM=$ninja")
                }
                cppFlags += listOf("-std=c++17", "-O3")
            }
        }
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
}
