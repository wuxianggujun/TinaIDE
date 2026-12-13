import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "me.rerere.ai"
    compileSdk = 37

    defaultConfig {
        minSdk = 26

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
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions.optIn.add("kotlin.uuid.ExperimentalUuidApi")
        compilerOptions.optIn.add("kotlin.time.ExperimentalTime")
    }
}

dependencies {
    implementation(project(":ai:common"))

    // Compose
    implementation(aiLibs.androidx.core.ktx)
    implementation(platform(aiLibs.androidx.compose.bom))
    implementation(aiLibs.androidx.material3)

    // okhttp
    api(aiLibs.okhttp)
    api(aiLibs.okhttp.sse)
    api(aiLibs.okhttp.logging)

    // kotlinx
    api(aiLibs.kotlinx.serialization.json)
    api(aiLibs.kotlinx.coroutines.core)
    api(aiLibs.kotlinx.datetime)

    // tests
    testImplementation(aiLibs.junit)
    androidTestImplementation(aiLibs.androidx.junit)
    androidTestImplementation(aiLibs.androidx.espresso.core)
}
