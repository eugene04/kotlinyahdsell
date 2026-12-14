import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.google.services)
}

// The server address comes from local.properties (API_BASE_URL=https://your-server.onrender.com/).
// Without it, debug builds talk to a server running on your computer (10.0.2.2 is the computer, seen from the emulator).
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val apiBaseUrl: String = (localProperties.getProperty("API_BASE_URL")
    ?: providers.gradleProperty("API_BASE_URL").orNull
    ?: "http://10.0.2.2:8080/").let { if (it.endsWith("/")) it else "$it/" }

// Release signing key. Every release build is signed with this one key, so a new
// version installs over the old one (and it can be the upload key for Google Play).
// On GitHub the values come from repository secrets (see .github/workflows/build.yml);
// on your own computer put the same names in local.properties. Without them, release
// builds fall back to the debug key, which differs between computers.
fun signingValue(name: String): String? =
    System.getenv(name)?.takeIf { it.isNotBlank() } ?: localProperties.getProperty(name)?.takeIf { it.isNotBlank() }
val releaseKeystore = signingValue("YAHDSELL_KEYSTORE_FILE")?.let { rootProject.file(it) }?.takeIf { it.isFile }

// GitHub numbers its runs, so each published build gets a higher version than the last.
val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()

android {
    namespace = "com.gari.yahdsell2"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.gari.yahdsell2"
        minSdk = 26
        targetSdk = 35
        versionCode = if (ciRunNumber != null) 100 + ciRunNumber else 2
        versionName = if (ciRunNumber != null) "2.0.$ciRunNumber" else "2.0"
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = signingValue("YAHDSELL_KEYSTORE_PASSWORD")
                keyAlias = signingValue("YAHDSELL_KEY_ALIAS") ?: "yahdsell"
                keyPassword = signingValue("YAHDSELL_KEY_PASSWORD") ?: signingValue("YAHDSELL_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            // Strip unused code and resources; proguard-rules.pro keeps what the app reads by name.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Phones use ARM chips. The x86 copies of the map and image-label libraries are
            // only for emulators and roughly doubled the download, so release builds leave them out.
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/INDEX.LIST",
                "/META-INF/io.netty.versions.properties",
                "/META-INF/DEPENDENCIES"
            )
        }
    }
}

dependencies {
    implementation(project(":shared"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.exifinterface)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)

    implementation(libs.coil.compose)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)

    // Free: device location, on-device image labels, open-source maps (no API key).
    implementation(libs.play.services.location)
    implementation(libs.mlkit.image.labeling)
    implementation(libs.maplibre.android)

    // Push notifications only (free on Firebase's no-cost Spark plan).
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)

    implementation(libs.ktor.client.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)

    testImplementation(libs.junit)
}
