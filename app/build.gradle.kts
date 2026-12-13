import com.wuxianggujun.tinaide.buildlogic.TinaAppAbiAggregationExtension
import com.wuxianggujun.tinaide.buildlogic.TinaAppVersioningExtension
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    id("tina.kotlin.quality")
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    id("kotlin-parcelize")
    id("tina.android.app.versioning")
    id("tina.android.app.abi-aggregation")
    id("tina.android.app.guardrails")
    id("tina.android.app.toolchain.assets")
    id("tina.android.app.treesitter")
    id("tina.android.app.mapping")
}

// Load release signing config from keystore.properties if present
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties()
if (keystorePropsFile.exists()) {
    keystoreProps.load(keystorePropsFile.inputStream())
}
// `appVersionCode` / `appVersionName` 由 `tina.android.app.versioning` 插件
// 写入 Android defaultConfig；版本相关消费方通过插件扩展访问。
// `buildId` 与 mapping 归档目录名同源，xCrash 墓碑据此反查唯一 mapping。
val appVersioning = extensions.getByType(TinaAppVersioningExtension::class.java)
val appBuildId = appVersioning.buildId
val abiAggregation =
    extensions.getByType(TinaAppAbiAggregationExtension::class.java)
val localDevAbi = abiAggregation.localDevAbi
val buildAllAbiRequested = abiAggregation.buildAllAbiRequested
val buildProotFromSource = providers.gradleProperty("tina.buildProotFromSource")
    .map { value ->
        value.equals("true", ignoreCase = true) ||
            value == "1" ||
            value.equals("yes", ignoreCase = true) ||
            value.equals("on", ignoreCase = true)
    }
    .getOrElse(true)
// `tina.releaseMapping.enabled` / `tina.releaseMapping.backupEnabled` 由
// `tina.android.app.mapping` 插件消费（见 build-logic/convention）。

android {
    namespace = "com.wuxianggujun.tinaide"
    compileSdk = 37

    // Opt-in real-device acceptance against the signed, minified Release APK.
    testBuildType = providers.gradleProperty("tina.instrumentationBuildType").getOrElse("debug")
    require(testBuildType in setOf("debug", "release")) {
        "tina.instrumentationBuildType must be debug or release"
    }

    defaultConfig {
        applicationId = "com.wuxianggujun.tinaide"
        minSdk = 28
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        if (testBuildType == "release") {
            testApplicationId = "com.wuxianggujun.tinaide.release.test"
        }

        // AegisHub 是日志/崩溃/反馈的唯一上报后端；留空时上报整体跳过，不回退任何旧接口。
        fun quotedConfigValue(value: String): String =
            "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val aegisHubBaseUrl = keystoreProps.getProperty("AEGISHUB_BASE_URL")
            ?: System.getenv("AEGISHUB_BASE_URL")
            ?: ""
        val aegisHubAppId = keystoreProps.getProperty("AEGISHUB_APP_ID")
            ?: System.getenv("AEGISHUB_APP_ID")
            ?: ""
        val aegisHubIngestKey = keystoreProps.getProperty("AEGISHUB_INGEST_KEY")
            ?: System.getenv("AEGISHUB_INGEST_KEY")
            ?: ""
        buildConfigField("String", "AEGISHUB_BASE_URL", quotedConfigValue(aegisHubBaseUrl))
        buildConfigField("String", "AEGISHUB_APP_ID", quotedConfigValue(aegisHubAppId))
        buildConfigField("String", "AEGISHUB_INGEST_KEY", quotedConfigValue(aegisHubIngestKey))

        // 构建标识：与 R8 mapping 归档目录名同源，崩溃墓碑据此定位唯一可反查的 mapping。
        buildConfigField("String", "BUILD_ID", "\"$appBuildId\"")

        // NDK 配置
        // 注意：当启用 ABI splits 时，不要在这里设置 abiFilters，否则会冲突
        // ndk {
        //     abiFilters += listOf("arm64-v8a", "x86_64")
        // }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-fexceptions", "-frtti")
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DTINA_BUILD_PROOT_FROM_SOURCE=${if (buildProotFromSource) "ON" else "OFF"}"
                )
                // 注意：当启用 ABI splits 时，不要在这里设置 abiFilters，否则会冲突
                // Gradle 会根据 splits.abi 配置自动构建对应的 ABI
            }
        }
    }

    // Define signing config before buildTypes so it can be referenced below
    if (keystoreProps.isNotEmpty()) {
        signingConfigs {
            create("release") {
                val storeFileProp = keystoreProps.getProperty("storeFile")
                val storePasswordProp = keystoreProps.getProperty("storePassword")
                val keyAliasProp = keystoreProps.getProperty("keyAlias")
                val keyPasswordProp = keystoreProps.getProperty("keyPassword")

                if (!storeFileProp.isNullOrBlank()) storeFile = rootProject.file(storeFileProp)
                if (!storePasswordProp.isNullOrBlank()) storePassword = storePasswordProp
                if (!keyAliasProp.isNullOrBlank()) keyAlias = keyAliasProp
                if (!keyPasswordProp.isNullOrBlank()) keyPassword = keyPasswordProp
            }
        }
    }

    buildTypes {
        release {
            // 启用代码压缩和混淆
            isMinifyEnabled = true
            // 启用资源压缩（移除未使用的资源）
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Attach signing config when keystore.properties is available
            if (keystoreProps.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("release")
            }

            // 发布版本：仅排除"工具链整包 rootfs"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    buildFeatures {
        buildConfig = true
        viewBinding = true
        compose = true
        aidl = true
        // ByteHook 以 Android prefab 形式提供 native 头文件与导入库,供
        // src/main/cpp 里的 sdl_asset_redirect GOT hook 通过 find_package 消费。
        prefab = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            // Native Graphics discovers JVM file-system providers outside Robolectric's
            // Android sandbox. Their SLF4J logger must not call the Android Log stub.
            test.systemProperty("slf4j.provider", "org.slf4j.helpers.NOP_FallbackServiceProvider")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }

    // Native packaging: old devices still rely on legacy jni layout
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // 不要 strip proot 相关的二进制文件
            // proot 是 PIE executable，strip 会破坏其执行能力
            keepDebugSymbols += listOf(
                "**/libproot.so",
                "**/libproot-loader.so",
                "**/libproot-loader32.so"
            )
        }
        resources {
            // JGit 和 JGit SSH Apache 都包含同名 OSGI 元数据文件，Android 运行时不使用
            pickFirsts += "OSGI-INF/l10n/plugin.properties"
            excludes += listOf(
                "META-INF/DEPENDENCIES",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                // zstd-jni 桌面平台 native（commons-compress 传递依赖,Android 上不可用）
                "win/**",
                "darwin/**",
                "linux/amd64/**",
                "linux/i386/**",
                "linux/aarch64/**",
                "linux/ppc64/**",
                "linux/mips64/**",
                "linux/s390x/**",
                // BouncyCastle Picnic 后量子签名查找表（JGit SSH 不使用）
                "org/bouncycastle/pqc/crypto/picnic/**",
                // Apache SSHD DH moduli（仅 SSH server 模式需要,本 app 是 client）
                "org/apache/sshd/moduli",
            )
        }
    }

    sourceSets {
        getByName("main") {
            jniLibs.directories.add("src/main/jniLibs")
            if (!buildProotFromSource) {
                jniLibs.directories.add("src/prebuiltProot/jniLibs")
            }
        }
    }

    // Ensure AAPT does not ignore libc++ private headers under c++/v1/__ios
    // Some default ignore patterns may exclude double-underscore directories in assets.
    @Suppress("UnstableApiUsage")
    androidResources {
        // Do not ignore any assets to ensure libc++ internals like c++/v1/__ios are packaged.
        ignoreAssetsPattern = ""
        // 禁止 AAPT 压缩已压缩的文件（tar.gz, proot binary 等）
        // 否则 assets.open() 可能无法正确读取
        // 注意：使用 tar_gz 而不是 tar.gz，因为 AAPT 会自动解压 .gz 文件导致 APK 体积增大
        noCompress += listOf("gz", "tar_gz", "proot", "xz", "sh")
    }

    // Lint: 先用 baseline 挡住历史遗留问题；后续迭代逐步消减（避免一次性修 500+ 个问题）
    lint {
        baseline = file("lint-baseline.xml")
        disable += setOf(
            // 当前项目存在大量历史遗留/未完整覆盖的多语言资源；短期不把“补齐所有翻译”作为阻断项（YAGNI）。
            "MissingTranslation",
        )
    }

    // ========== Tree-sitter Queries ==========
    // queries 由 :app:syncTreeSitterQueries 手动同步到 src/main/assets 并提交到仓库；
    // 不在构建时自动生成（避免每次 build 联网/耗时，也避免 build/clean 导致资源丢失）。

    // ========== ABI 分离构建 ==========
    // 重要：splits.abi 只会拆分 native libs（so），不会为不同 split 生成不同的 assets。
    // 如果需要将 assets/android-sysroot、assets/proot 等“按 ABI 分离打包”，必须使用 productFlavors。
    flavorDimensions += "abi"
    productFlavors {
        create("arm64") {
            dimension = "abi"
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
        create("x86_64") {
            dimension = "abi"
            ndk {
                abiFilters += "x86_64"
            }
        }
    }
}

androidComponents {
    beforeVariants(selector().all()) { variantBuilder ->
        val abiFlavor = variantBuilder.productFlavors
            .firstOrNull { (dimension, _) -> dimension == "abi" }
            ?.second
            ?: return@beforeVariants
        if (!buildAllAbiRequested && abiFlavor != localDevAbi) {
            variantBuilder.enable = false
        }
    }
    onVariants(selector().all()) { variant ->
        val targetAbi = when (
            variant.productFlavors
                .firstOrNull { (dimension, _) -> dimension == "abi" }
                ?.second
        ) {
            "arm64" -> "arm64-v8a"
            "x86_64" -> "x86_64"
            else -> null
        }
        val abiVersionCode = when (targetAbi) {
            "arm64-v8a" -> 2
            "x86_64" -> 1
            else -> 0
        }
        variant.outputs.forEach { output ->
            output.versionCode.orNull?.let { baseVersionCode ->
                output.versionCode.set(baseVersionCode * 10 + abiVersionCode)
            }
            if (targetAbi != null) {
                // 输出文件名统一为「应用名-版本号-ABI-构建类型」，便于分发时一眼区分。
                // 用惰性 map 读取 versionName，避免配置期属性尚未就绪时读到空值。
                val buildType = variant.buildType
                output.outputFileName.set(
                    output.versionName.map { versionName ->
                        "TinaIDE-${versionName ?: "unversioned"}-$targetAbi-$buildType.apk"
                    }
                )
            }
        }
    }
}

// proot 现在直接放在 jniLibs 目录中（作为 libproot.so），不再从 assets 复制
// PRoot 已不再依赖 libtalloc（不从 assets 解压）

// ABI 专属 assets 通过 flavor/buildType sourceSet 目录提供：
// - sysroot: app/src/arm64/assets/android-sysroot/、app/src/x86_64/assets/android-sysroot/
// - proot:   app/src/<abiFlavor>/assets/proot/<abi>/（debug 的 rootfs.tar.gz 在 app/src/<abiFlavor>Debug/assets/）

// 本地默认只启用一个 ABI 变体（默认 arm64，可用 -Ptina.devAbi=x86_64 切换）。
// 显式运行 assembleReleaseAllAbi / assembleDebugAllAbi，或传 -Ptina.allAbi=true 时恢复全部 ABI。
// ABI 聚合任务与 CMake native 挂接已由 `tina.android.app.abi-aggregation`
// 插件统一注册（见 build-logic/convention）。

// `verifyTinaToolchainAssets` 任务与相关挂接逻辑已由
// `tina.android.app.toolchain.assets` 插件注册（见 build-logic/convention）。

// Tree-sitter 查询同步（syncTreeSitterQueries）、语言注册表生成
// （generateTreeSitterLanguageRegistry）与 main 源集注入均由
// `tina.android.app.treesitter` 插件提供（见 build-logic/convention）。

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.material)
    implementation(libs.androidx.activity)

    // ===== 内部模块 =====
    implementation(project.dependencies.project(":core:apk-builder"))
    implementation(project.dependencies.project(":core:common"))
    implementation(project.dependencies.project(":core:language-support"))
    implementation(project.dependencies.project(":core:compile"))
    implementation(project.dependencies.project(":core:config"))
    implementation(project.dependencies.project(":core:database"))
    implementation(project.dependencies.project(":core:designsystem"))
    implementation(project.dependencies.project(":core:crash"))
    implementation(project.dependencies.project(":core:debug"))
    implementation(project.dependencies.project(":core:git"))
    implementation(project.dependencies.project(":core:i18n"))
    implementation(project.dependencies.project(":core:linux-desktop"))
    implementation(project.dependencies.project(":core:logging"))
    implementation(project.dependencies.project(":core:lsp"))
    implementation(project.dependencies.project(":core:ndk"))
    implementation(project.dependencies.project(":core:network"))
    implementation(project.dependencies.project(":core:packages"))
    implementation(project.dependencies.project(":core:plugin"))
    implementation(project.dependencies.project(":core:project"))
    implementation(project.dependencies.project(":core:storage"))
    implementation(project.dependencies.project(":core:proot"))
    implementation(project.dependencies.project(":core:search"))
    implementation(project.dependencies.project(":core:security"))
    implementation(project.dependencies.project(":core:text-engine"))
    implementation(project.dependencies.project(":core:tree-sitter"))
    implementation(project.dependencies.project(":core:tree-sitter-grammars"))
    implementation(project.dependencies.project(":core:editor-view"))
    implementation(project.dependencies.project(":core:editor-lsp"))

    // ===== 功能层 =====
    implementation(project.dependencies.project(":feature:editor"))
    implementation(project.dependencies.project(":feature:help"))
    implementation(project.dependencies.project(":feature:output"))
    implementation(project.dependencies.project(":feature:packages"))
    implementation(project.dependencies.project(":feature:projectlist"))
    implementation(project.dependencies.project(":feature:settings"))
    implementation(project.dependencies.project(":feature:terminal"))
    implementation(project.dependencies.project(":feature:tutorial"))
    implementation(project.dependencies.project(":feature:viewer"))
    implementation(project.dependencies.project(":feature:wizard"))
    implementation(project.dependencies.project(":feature:workspace"))

    // Koin DI
    implementation(libs.koin.android)
    implementation(libs.koin.compose)

    // Kotlin Serialization
    implementation(libs.kotlinx.serialization.json)

    // Embedded RikkaHub UI and runtime. Resolved from external/rikkahub via composite build.
    implementation("me.rerere.rikkahub:rikkahub-embedded") {
        exclude(group = "com.termux.termux-app", module = "terminal-emulator")
        exclude(group = "com.termux.termux-app", module = "terminal-view")
    }

    // LuaJava Android native runtime. core:plugin owns the Java API dependency;
    // the app must package liblua54.so for script/hybrid plugins.
    runtimeOnly("party.iroiro.luajava:android:${libs.versions.luajava.get()}:lua54@aar")

    // Tree-sitter parser 与 grammar pack 分离：宿主显式装配 grammar，
    // GenerateTreeSitterLanguageRegistry 从 :core:tree-sitter-grammars 读取声明。

    // CMake 解析器
    implementation(project.dependencies.project(":core:cmake"))

    // Termux 终端模块（Apache 2.0 许可证）
    implementation(project.dependencies.project(":termux-terminal:terminal-view"))

    // Kotlin Coroutines for async operations
    implementation(libs.kotlinx.coroutines)
    coreLibraryDesugaring(libs.desugar)

    // ByteHook - PLT/GOT hook（MIT 许可,与 GPL-3.0 兼容）。
    // 用于在 :sdl2 / :sdl 图形运行进程内 hook libSDL2/libSDL3 的 fopen 家族,
    // 把落在 getFilesDir() 下、实际不存在的相对资源重定向回项目目录。
    // 通过 Android prefab 暴露 native 库,由 src/main/cpp/sdl_asset_redirect 消费。
    implementation(libs.bytehook)

    // bytehook 的 POM 传递依赖 shadowhook（inline hook）。shadowhook 只有 arm 后端,
    // 上游未发布 x86/x86_64 库,导致 x86_64 变体在 configureCMake 阶段报 CXX1210
    // "No compatible library found [//shadowhook/shadowhook]"。经 readelf 核实:
    //   - arm64 libbytehook.so NEEDED libshadowhook.so（生产包真依赖,不能动）
    //   - x86_64 libbytehook.so 自包含,不 NEEDED shadowhook
    // 因此仅对 x86_64 变体排除该传递依赖,让模拟器构建可用;arm64 完全不受影响。
    configurations.matching { it.name.startsWith("x86_64") }.configureEach {
        exclude(group = "com.bytedance.android", module = "shadowhook")
    }

    // AndroidX Lifecycle (ViewModel + StateFlow)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.viewmodel.compose)

    // Jetpack Compose (Open source licenses page)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    implementation(libs.activity.compose)

    // 沉浸式状态栏和导航栏（本地源码模块，避免 JitPack 网络超时）
    implementation(project.dependencies.project(":immersionbar-local"))
    implementation(project.dependencies.project(":immersionbar-ktx-local"))

    // Android rsync - 用于远程 LSP 项目同步（增量传输）
    // https://github.com/ribbons/android-rsync
    // 注意：使用本地构建的 16KB 对齐版本（位于 jniLibs/），不再使用 Maven 依赖
    // 原因：Maven 版本不支持 Android 15+ 的 16KB 页面大小要求
    // 详见：docs/design/16KB-Page-Alignment-Fix.md
    // implementation("com.nerdoftheherd:android-rsync:3.4.1")

    // 升级迁移：取消旧服务遗留的周期任务，避免系统继续尝试实例化已删除的 Worker。
    implementation(libs.work.runtime)

    // Timber - 日志框架（支持文件日志）
    implementation(libs.timber)

    // Coil - 图片加载（用于图片预览器和 Markdown 渲染）
    // Coil 3.3.0 会携带更高版本的 kotlin-stdlib 约束，统一排除后交由项目 Kotlin 版本管理。
    implementation(libs.coil.compose) {
        exclude(group = "org.jetbrains.kotlin")
    }
    implementation(libs.coil.network.okhttp) {
        exclude(group = "org.jetbrains.kotlin")
    }
    implementation(libs.coil.svg) {
        // SVG 支持
        exclude(group = "org.jetbrains.kotlin")
    }
    implementation(libs.coil.gif) {
        // GIF 支持
        exclude(group = "org.jetbrains.kotlin")
    }

    // JetBrains Markdown Parser - Markdown AST 解析（AI 聊天自研渲染层）
    implementation(libs.jetbrains.markdown)

    // LaTeX 数学公式渲染（AI 回复中的数学公式）
    // 这些库的 POM 会把 kotlin-stdlib 严格钉到 2.3.0，会破坏项目统一的 Kotlin 编译链。
    implementation(libs.jlatexmath) {
        exclude(group = "org.jetbrains.kotlin")
    }
    implementation(libs.jlatexmath.font.greek) {
        exclude(group = "org.jetbrains.kotlin")
    }
    implementation(libs.jlatexmath.font.cyrillic) {
        exclude(group = "org.jetbrains.kotlin")
    }

    // HTML 块解析（Markdown 中嵌入的 HTML 内容）
    implementation(libs.jsoup)

    // Unit tests (JVM)
    testImplementation(libs.junit)
    testImplementation(libs.tests.google.truth)
    testImplementation(libs.tests.kotlinx.coroutines)
    testImplementation(libs.tests.mockk)
    testImplementation(libs.tests.robolectric)

    // Instrumentation tests (Android)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}

// Kotlin 2.x 编译器选项（替代已废弃的 kotlinOptions.jvmTarget）
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// `backupMappingFiles` 任务及其 release `finalizedBy` 挂接逻辑已由
// `tina.android.app.mapping` 插件统一注册（见 build-logic/convention）。
// 可通过以下 gradle 属性控制：
// - `tina.releaseMapping.enabled`（默认 true）
// - `tina.releaseMapping.backupEnabled`（默认 true）
// `checkNoAndroidUtilLog` 守卫任务与 `preBuild` 挂接已由
// `tina.android.app.guardrails` 插件统一注册（见 build-logic/convention）。
