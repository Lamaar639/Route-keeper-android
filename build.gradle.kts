// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.google.services) apply false
}

project(":app") {
    plugins.withId("com.android.application") {
        apply(plugin = "com.google.gms.google-services")
        dependencies {
            "implementation"(platform(libs.firebase.bom))
            "implementation"(libs.firebase.ai)
            "implementation"(libs.firebase.appcheck.recaptcha)
            "implementation"(libs.firebase.appcheck.debug)
            "implementation"(libs.mlkit.text.recognition)
            "implementation"(libs.androidx.exifinterface)
        }
    }
}
