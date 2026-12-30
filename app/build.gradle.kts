plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Firefox-Bausteine von Mozilla, bringen die passende GeckoView mit
val mozilla = "162.0.2"

android {
    namespace = "de.spule.browser"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    // Release-APKs sind unsigniert, scripts/sign.sh signiert sie mit dem privaten Schlüssel
    defaultConfig {
        applicationId = "de.spule.browser"
        minSdk = 28 // Erst ab Android 9 gibt es den Schlüsselwechsel (Signatur v3)
        targetSdk = 36
        versionCode = 6
        versionName = "0.6"
        ndk { abiFilters += (findProperty("abi") as String? ?: "arm64-v8a") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    lint { checkReleaseBuilds = false }
    buildFeatures { compose = true; viewBinding = true; buildConfig = true }
    packaging { jniLibs.useLegacyPackaging = true }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

// GeckoView (omni) enthält glean-native schon selbst
configurations.configureEach {
    resolutionStrategy.capabilitiesResolution.withCapability("org.mozilla.telemetry:glean-native") {
        candidates.firstOrNull { it.id.displayName.contains("geckoview") }?.let { select(it) }
    }
}

dependencies {
    listOf(
        "browser-engine-gecko", "browser-state", "browser-session-storage", "browser-storage-sync", "browser-thumbnails",
        "browser-icons", "concept-engine", "concept-fetch", "concept-storage", "feature-addons",
        "feature-app-links", "feature-contextmenu", "feature-downloads", "feature-findinpage", "feature-intent", "feature-media",
        "feature-prompts", "feature-readerview", "feature-session", "feature-sitepermissions", "feature-tabs", "feature-webcompat",
        "lib-dataprotect", "lib-fetch-httpurlconnection", "lib-state", "service-sync-logins", "support-base", "support-ktx",
        "support-locale", "support-utils", "support-webextensions", "service-sync-autofill", "browser-errorpages", "ui-widgets", "concept-base", "concept-toolbar", "feature-webauthn",
    ).forEach { implementation("org.mozilla.components:$it:$mozilla") }

    implementation("org.mozilla.appservices:init_rust_components:162.0") // Verschlüsselung für Passwörter

    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.biometric:biometric:1.4.0")
    implementation("androidx.fragment:fragment-ktx:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-process:2.11.1")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.2.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("com.google.android.material:material:1.14.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20251224") // im Test gibt es nur leere Hüllen der Android-Klassen
}
