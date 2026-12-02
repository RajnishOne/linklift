// LinkLift engine: media extraction and download building blocks shared by LinkLift and other
// apps. Consumed as an included build (and later as a git submodule) via the coordinates
// "com.rjnsdev.linklift.engine:<module>".
plugins {
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.chaquopy) apply false
}

subprojects {
    group = "com.rjnsdev.linklift.engine"
    version = "0.1.0"
}
