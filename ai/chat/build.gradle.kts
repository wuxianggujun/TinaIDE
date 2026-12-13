import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.legacy.kapt)
}

android {
    namespace = "com.wuxianggujun.tinaide.ai"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
        buildConfigField("boolean", "ENABLE_DOCUMENT_PROMPT_PARSERS", "false")
        buildConfigField("boolean", "ENABLE_SIMPLE_FTS_TOKENIZER", "false")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += "lib/*/libtermux.so"
        }
    }

    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions.optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
        compilerOptions.optIn.add("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
        compilerOptions.optIn.add("androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi")
        compilerOptions.optIn.add("androidx.compose.animation.ExperimentalAnimationApi")
        compilerOptions.optIn.add("androidx.compose.animation.ExperimentalSharedTransitionApi")
        compilerOptions.optIn.add("androidx.compose.foundation.ExperimentalFoundationApi")
        compilerOptions.optIn.add("androidx.compose.foundation.layout.ExperimentalLayoutApi")
        compilerOptions.optIn.add("kotlin.uuid.ExperimentalUuidApi")
        compilerOptions.optIn.add("kotlin.time.ExperimentalTime")
        compilerOptions.optIn.add("kotlinx.coroutines.ExperimentalCoroutinesApi")
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(
        project.layout.projectDirectory.file("compose_compiler_config.conf")
    )
}

kapt {
    arguments {
        arg("room.schemaLocation", project.file("schemas").absolutePath)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(aiLibs.androidx.core.ktx)
    implementation(aiLibs.androidx.lifecycle.runtime.ktx)
    implementation(aiLibs.androidx.lifecycle.process)
    implementation(aiLibs.androidx.work.runtime.ktx)
    implementation(aiLibs.androidx.browser)
    implementation(aiLibs.androidx.profileinstaller)
    compileOnly(project(":termux-terminal:terminal-view"))
    implementation(aiLibs.guava.listenablefuture)

    implementation(aiLibs.androidx.activity.compose)
    implementation(platform(aiLibs.androidx.compose.bom))
    implementation(aiLibs.androidx.ui)
    implementation(aiLibs.androidx.ui.graphics)
    implementation(aiLibs.androidx.ui.tooling.preview)
    implementation(aiLibs.androidx.material3)
    implementation(aiLibs.androidx.material3.adaptive)
    implementation(aiLibs.androidx.material3.adaptive.layout)

    implementation(aiLibs.androidx.navigation3.runtime)
    implementation(aiLibs.androidx.navigation3.ui)
    implementation(aiLibs.androidx.lifecycle.viewmodel.navigation3)
    implementation(aiLibs.androidx.material3.adaptive.navigation3)

    implementation(aiLibs.androidx.datastore.preferences)
    implementation(aiLibs.metadata.extractor)
    implementation(aiLibs.haze)
    implementation(aiLibs.haze.blur)
    implementation(aiLibs.haze.blur.materials)

    implementation(platform(aiLibs.koin.bom))
    implementation(aiLibs.koin.android)
    implementation(aiLibs.koin.compose)

    implementation(aiLibs.jetbrains.markdown)
    implementation(aiLibs.okhttp)
    implementation(aiLibs.okhttp.sse)

    implementation(aiLibs.ktor.client.core)
    implementation(aiLibs.ktor.client.okhttp)
    implementation(aiLibs.ktor.client.content.negotiation)
    implementation(aiLibs.ktor.serialization.kotlinx.json)

    implementation(aiLibs.ucrop)
    implementation(aiLibs.pebble)
    implementation(aiLibs.diffutils)

    implementation(aiLibs.coil.compose)
    implementation(aiLibs.coil.gif)
    implementation(aiLibs.coil.okhttp)
    implementation(aiLibs.coil.svg)
    implementation(aiLibs.coil.cache.control)

    implementation(aiLibs.kotlinx.serialization.json)
    implementation(aiLibs.zxing.core)
    implementation(aiLibs.androidx.exifinterface)

    implementation(aiLibs.androidx.room.runtime)
    implementation(aiLibs.androidx.room.ktx)
    implementation(aiLibs.androidx.room.paging)
    kapt(aiLibs.androidx.room.compiler)

    implementation(aiLibs.androidx.paging.runtime)
    implementation(aiLibs.androidx.paging.compose)
    implementation(aiLibs.commons.text)
    implementation(aiLibs.sonner)
    implementation(aiLibs.reorderable)
    implementation(aiLibs.lucide.icons)
    implementation(aiLibs.huge.icons)
    implementation(aiLibs.image.viewer)

    implementation(aiLibs.jlatexmath)
    implementation(aiLibs.jlatexmath.font.greek)
    implementation(aiLibs.jlatexmath.font.cyrillic)

    implementation(aiLibs.modelcontextprotocol.kotlin.sdk)
    implementation(aiLibs.jmdns)
    implementation(aiLibs.slf4j.api)
    implementation(aiLibs.slf4j.android)
    implementation(aiLibs.sqlite.android)

    implementation(project(":ai:providers"))
    implementation(project(":ai:highlight"))
    implementation(project(":ai:search"))
    implementation(project(":ai:speech"))
    implementation(project(":ai:common"))
    implementation(project(":ai:material3"))
    implementation(project(":ai:workspace"))
    implementation(kotlin("reflect"))

    debugImplementation(aiLibs.androidx.ui.tooling)
    debugImplementation(aiLibs.androidx.ui.test.manifest)
    testImplementation(aiLibs.junit)
    testImplementation(aiLibs.robolectric)
    testImplementation(platform(aiLibs.androidx.compose.bom))
    testImplementation(aiLibs.androidx.ui.test.junit4)
    androidTestImplementation(aiLibs.androidx.junit)
    androidTestImplementation(aiLibs.androidx.room.testing)
}
