import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.truthofmatthew.myna"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.truthofmatthew.myna"
        minSdk = 31
        targetSdk = 37
        versionCode = 6
        versionName = "0.3.0"
    }
    buildFeatures { compose = true }
    // R8 shrinks and optimizes release builds; Compose in particular runs far smoother optimized.
    buildTypes.getByName("release") {
        isMinifyEnabled = true
        isShrinkResources = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }

    // Release signing: local.properties (not in git) holds releaseKeystoreProperties=<path to keystore.properties>.
    // Without it, release builds come out unsigned.
    val local = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
    val keystore = local.getProperty("releaseKeystoreProperties")?.let { path -> Properties().apply { file(path).inputStream().use { load(it) } } }
    if (keystore != null) {
        signingConfigs.create("release") {
            storeFile = file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("release")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    testImplementation("junit:junit:4.13.2")
}
