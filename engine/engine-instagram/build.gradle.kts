// Instagram post/reel extraction in Kotlin (page HTML, embed/JSON endpoints, GraphQL). Works
// without Python; engine-python can plug in Instaloader/yt-dlp via InstagramResolverPlugin.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.rjnsdev.linklift.engine.instagram"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
}

dependencies {
    api(project(":engine-core"))
    implementation(libs.jsoup)
    testImplementation(libs.junit)
}
