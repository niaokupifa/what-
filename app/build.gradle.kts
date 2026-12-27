plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Keep the Android 15 runtime download opt-in for the fast JVM suite.
val uiSmoke = providers.gradleProperty("uiSmoke").isPresent

android {
    namespace = "com.whatorb.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.whatorb.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 20
        versionName = "11.3.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    androidResources {
        noCompress += listOf("zdb")
    }

    buildTypes {
        debug {
            applicationIdSuffix = if (providers.gradleProperty("sideBySide").isPresent) ".preview2" else ".preview"
            versionNameSuffix = "-preview"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
        viewBinding = true
    }

    if (uiSmoke) {
        sourceSets.getByName("test").java.srcDir("src/uiSmoke/java")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = uiSmoke
        unitTests.isReturnDefaultValues = true
        unitTests.all { test ->
            if (uiSmoke) {
                test.systemProperty(
                    "robolectric.dependency.repo.url",
                    "https://maven-central.storage-download.googleapis.com/maven2"
                )
            }
            System.getProperty("whatorb.screenshots")?.let { dir ->
                test.systemProperty("whatorb.screenshots", dir)
            }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.fragment:fragment-ktx:1.8.2")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // On-device offline Latin OCR (works without Google Play Services on all Android phones)
    implementation("com.google.mlkit:text-recognition:16.0.1")

    if (uiSmoke) {
        testImplementation("org.robolectric:robolectric:4.14.1")
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.json:json:20240303")
    testImplementation("org.xerial:sqlite-jdbc:3.46.1.0")
}
