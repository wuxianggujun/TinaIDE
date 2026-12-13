plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "me.rerere.highlight"
    compileSdk = 37

    defaultConfig {
        minSdk = 24

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    buildFeatures {
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform(aiLibs.androidx.compose.bom))
    implementation(aiLibs.androidx.ui)
    implementation(aiLibs.androidx.ui.graphics)
    implementation(aiLibs.androidx.ui.tooling.preview)
    implementation(aiLibs.androidx.material3)
    api(aiLibs.quickjs)
    implementation(aiLibs.kotlinx.serialization.json)
    implementation(aiLibs.kotlinx.coroutines.core)
}
