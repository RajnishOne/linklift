import java.io.File
import java.util.Properties

// Embedded Python (Chaquopy) running yt-dlp and Instaloader, plus the QuickJS executable yt-dlp
// uses for YouTube JS challenges. Chaquopy allows the plugin in only ONE module per app: apps must
// not apply com.chaquo.python themselves when they depend on this module.
//
// Consumers must keep native libraries extracted (android:extractNativeLibs="true" and
// packaging.jniLibs.useLegacyPackaging = true): QuickJS (libqjs.so) is an executable that yt-dlp
// starts from nativeLibraryDir.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.chaquopy)
}

// python.path from engine/local.properties, or from the including project's local.properties.
fun localProperty(name: String): String? = listOf(
    rootProject.file("local.properties"),
    rootProject.file("../local.properties"),
).firstNotNullOfOrNull { file ->
    if (!file.exists()) return@firstNotNullOfOrNull null
    Properties().apply { file.inputStream().use(::load) }.getProperty(name)?.takeIf { it.isNotBlank() }
}

android {
    namespace = "com.rjnsdev.linklift.engine.python"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Required by Chaquopy; consuming apps must use the same (or a subset of) ABIs.
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments("-DANDROID_STL=c++_static")
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
}

val pythonTargetVersion = "3.13"
val customPythonPath = localProperty("python.path")?.takeIf { File(it).exists() }
val detectedPython = customPythonPath ?: listOf(
    "/opt/homebrew/bin/python$pythonTargetVersion",
    "/usr/local/bin/python$pythonTargetVersion",
    "/usr/bin/python$pythonTargetVersion",
).firstOrNull { File(it).exists() }

chaquopy {
    defaultConfig {
        version = pythonTargetVersion
        if (detectedPython != null) {
            buildPython(detectedPython)
        }
        pip {
            // Unpinned on purpose: yt-dlp must track YouTube changes (see LinkLift 5887fcd).
            install("instaloader")
            install("yt-dlp")
            install("yt-dlp-ejs")
        }
    }
}

dependencies {
    api(project(":engine-core"))
    // PythonInstagramResolver plugs Instaloader/yt-dlp into the Instagram extractor.
    api(project(":engine-instagram"))
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
