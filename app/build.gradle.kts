plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val run = System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 1
val repo = System.getenv("GITHUB_REPOSITORY") ?: "darulkirom/SaveEditor"

android {
    namespace = "com.darulkirom.saveeditor"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        applicationId = "com.darulkirom.saveeditor"
        minSdk = 26
        targetSdk = 37
        versionCode = run
        versionName = "1.0.$run"
        buildConfigField("String", "UPDATE_REPO", "\"$repo\"")
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        create("testkey") {
            storeFile = rootProject.file("testkey.p12")
            storeType = "pkcs12"
            storePassword = "android"
            keyAlias = "testkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        release { signingConfig = signingConfigs.getByName("testkey") }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
        optIn.add("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
        optIn.add("androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi")
    }
}

dependencies {
    implementation("androidx.compose.ui:ui:1.13.1")
    implementation("androidx.compose.foundation:foundation:1.13.1")
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.compose.material3:material3-adaptive-navigation-suite:1.5.0")
    implementation("androidx.compose.material3.adaptive:adaptive-layout:1.3.0")
    implementation("androidx.compose.material3.adaptive:adaptive-navigation:1.3.0")
    implementation("com.materialkolor:material-kolor:5.0.1")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core:1.17.0")
}
