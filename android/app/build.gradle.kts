plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The signing key is never kept in the repo. Give its path and password with
// TM_KEYSTORE / TM_KEYSTORE_PASSWORD (environment variables or GitHub secrets).
val ks = System.getenv("TM_KEYSTORE")
val ksPass = System.getenv("TM_KEYSTORE_PASSWORD")

android {
    namespace = "uk.co.travelmesh.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "uk.co.travelmesh.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "1.1"
    }

    signingConfigs {
        if (ks != null && ksPass != null) create("release") {
            storeFile = file(ks)
            storePassword = ksPass
            keyAlias = "travelmesh"
            keyPassword = ksPass
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (ks != null && ksPass != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation("com.google.androidbrowserhelper:androidbrowserhelper:2.5.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test:core:1.6.1")
}
