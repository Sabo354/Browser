plugins {
    id("com.android.application")
}

val geckoVersion = "162.0.20261218144139"

android {
    namespace = "de.spule.browser"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    // Release-APKs sind unsigniert, scripts/sign.sh signiert sie mit dem privaten Schlüssel
    defaultConfig {
        applicationId = "de.spule.browser"
        minSdk = 28 // Erst ab Android 9 gibt es den Schlüsselwechsel (Signatur v3)
        targetSdk = 36
        versionCode = 3
        versionName = "0.3"
        ndk { abiFilters += (findProperty("abi") as String? ?: "arm64-v8a") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { checkReleaseBuilds = false }
    buildFeatures { viewBinding = true; buildConfig = true }
    packaging { jniLibs.useLegacyPackaging = true }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("org.mozilla.geckoview:geckoview:$geckoVersion")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-ktx:1.11.0")
    implementation("com.google.android.material:material:1.13.0")
}
