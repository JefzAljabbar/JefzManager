plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// versionCode naik otomatis di setiap build GitHub -> APK baru bisa menimpa yang lama
val vCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "com.jefz.manager"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.jefz.manager"
        minSdk = 24
        targetSdk = 34
        versionCode = vCode
        versionName = "1.0.$vCode"
    }
    // Keystore TETAP (di-commit) -> tanda tangan selalu sama -> update tanpa uninstall
    signingConfigs {
        create("jefz") {
            storeFile = file("jefz.jks")
            storePassword = "jefzmanager"
            keyAlias = "jefz"
            keyPassword = "jefzmanager"
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("jefz")
            isMinifyEnabled = false
        }
        debug { signingConfig = signingConfigs.getByName("jefz") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    lint { abortOnError = false; checkReleaseBuilds = false }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("io.coil-kt:coil-video:2.6.0")
}
