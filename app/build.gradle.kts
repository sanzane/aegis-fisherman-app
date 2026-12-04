plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.aegis.fisherman"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aegis.fisherman"
        // minSdk 26 required for reliable BLE GATT callbacks used by the boat-unit link
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0-scaffold"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += "-Xskip-metadata-version-check"
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        noCompress += "tflite"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // Core / lifecycle
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")

    // Compose
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // Room (local offline database: trip logs, cached weather, fish species, restricted zones)
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")

    // WorkManager (background "sync before you sail" downloads)
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    // Offline-capable map (supports pre-downloaded MBTiles for bathymetry / nautical chart overlays,
    // unlike Google Maps SDK which requires a live tile connection)
    implementation("org.osmdroid:osmdroid-android:6.1.18")

    // JSON parsing for BLE payloads from the ESP32 and for bundled/downloaded data packs
    implementation("com.google.code.gson:gson:2.11.0")

    // DataStore (user preferences: home fishing ground, country code for SOS calls)
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // Base Material theme (XML) required by the manifest's launch theme
    implementation("com.google.android.material:material:1.12.0")

    // Offline ML inference (LiteRT) for fish species classification
    implementation("com.google.ai.edge.litert:litert:2.3.0")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}
