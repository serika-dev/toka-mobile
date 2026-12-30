import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Release signing lives outside the repo (see ../../README.md). Without it a
// release build is signed with the debug key, which is fine for trying it out.
val signing = Properties().apply {
    val file = File(System.getenv("TOKA_SIGNING") ?: "${System.getProperty("user.home")}/.config/serika-toka/signing.properties")
    if (file.exists()) file.inputStream().use(::load)
}

android {
    namespace = "dev.serika.toka"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.serika.toka"
        minSdk = 26
        targetSdk = 36
        versionCode = 11
        versionName = "1.1.6"
        // Another server for development: ./gradlew assembleDebug -Ptoka.url=http://10.0.2.2:3000
        buildConfigField("String", "BASE_URL", "\"${providers.gradleProperty("toka.url").getOrElse("https://toka.serika.dev")}\"")
        // Public identifiers of the Firebase app "Toka Android" (project serikacord), for push.
        buildConfigField("String", "FIREBASE_APP_ID", "\"1:718956931916:android:4f7c860e825a287bda7de9\"")
        buildConfigField("String", "FIREBASE_PROJECT", "\"serikacord\"")
        buildConfigField("String", "FIREBASE_SENDER", "\"718956931916\"")
        buildConfigField("String", "FIREBASE_API_KEY", "\"AIzaSyAchhCdbYQCUbihhqctzuvxo0Lo3-_UtAw\"")
    }

    signingConfigs {
        if (signing.containsKey("storeFile")) {
            create("release") {
                storeFile = File(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            // For Google Play's crash reports.
            ndk { debugSymbolLevel = "FULL" }
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Lint runs on its own (./gradlew lintRelease), not in every release build.
    lint { checkReleaseBuilds = false }
    packaging { resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin") }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.navigation)
    implementation(libs.androidx.splashscreen)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.okhttp.sse)
    implementation(libs.coil.compose)
    implementation(libs.coil.okhttp)
    implementation(libs.coil.gif)
    implementation(libs.firebase.messaging)
    testImplementation(libs.junit)
}
