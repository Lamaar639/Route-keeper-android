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
        val hasGoogleServicesConfig = listOf(
            "google-services.json",
            "src/main/google-services.json",
            "src/release/google-services.json",
            "src/debug/google-services.json"
        ).any { project.file(it).exists() }

        if (hasGoogleServicesConfig) {
            apply(plugin = "com.google.gms.google-services")
        } else {
            logger.warn("google-services.json not found in app/; skipping Google Services plugin so build can proceed.")
        }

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
