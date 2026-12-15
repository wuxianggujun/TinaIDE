import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "me.rerere.common"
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
    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions.optIn.add("kotlin.uuid.ExperimentalUuidApi")
        compilerOptions.optIn.add("kotlin.time.ExperimentalTime")
    }
}

dependencies {
    // okhttp
    api(aiLibs.okhttp)
    api(aiLibs.okhttp.sse)
    api(aiLibs.okhttp.logging)

    // kotlinx
    api(aiLibs.kotlinx.serialization.json)
    api(aiLibs.kotlinx.coroutines.core)
    api(aiLibs.kotlinx.datetime)

    // apache commons
    api(aiLibs.commons.text)

    // floating
    // https://github.com/Petterpx/FloatingX
    api(aiLibs.floatingx)
    api(aiLibs.floatingx.compose)

    implementation(aiLibs.androidx.core.ktx)
    implementation(aiLibs.androidx.appcompat)
    implementation(aiLibs.material)

    // quickjs
    api(aiLibs.quickjs)

    testImplementation(aiLibs.junit)
    androidTestImplementation(aiLibs.androidx.junit)
    androidTestImplementation(aiLibs.androidx.espresso.core)
}
