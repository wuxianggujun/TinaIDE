package com.wuxianggujun.tinaide.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.gyf.immersionbar.ktx.immersionBar
import com.wuxianggujun.tinaide.core.config.IConfigManager
import com.wuxianggujun.tinaide.core.config.Prefs
import com.wuxianggujun.tinaide.core.packages.PackageManagerNavigation
import com.wuxianggujun.tinaide.plugin.EditorThemeIndex
import com.wuxianggujun.tinaide.plugin.PluginHostLogSources
import com.wuxianggujun.tinaide.plugin.PluginLogManager
import com.wuxianggujun.tinaide.plugin.PluginManager
import com.wuxianggujun.tinaide.plugin.lsp.LspPluginManager
import com.wuxianggujun.tinaide.ui.compose.screens.help.HelpScreen
import com.wuxianggujun.tinaide.ui.compose.screens.help.HelpViewModel
import com.wuxianggujun.tinaide.ui.compose.screens.packages.PackageManagerScreen
import com.wuxianggujun.tinaide.ui.compose.screens.settings.SettingsRoute
import com.wuxianggujun.tinaide.ui.compose.screens.settings.SettingsScreen
import com.wuxianggujun.tinaide.ui.compose.screens.settings.SettingsViewModel
import com.wuxianggujun.tinaide.ui.theme.TinaIDETheme
import com.wuxianggujun.tinaide.ui.wizard.NewProjectWizardActivity
import com.wuxianggujun.tinaide.ui.workspace.DependencyInstallActivity
import com.wuxianggujun.tinaide.ui.workspace.InstallLogActivity
import com.wuxianggujun.tinaide.ui.workspace.PRootLogActivity
import com.wuxianggujun.tinaide.ai.TinaAiSettingsPane
import org.koin.androidx.viewmodel.ext.android.viewModel as koinViewModel
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import timber.log.Timber

internal object SettingsActivitySupport {
    private val initialRoutes = listOf(
        SettingsRoute.Root,
        SettingsRoute.Editor,
        SettingsRoute.Lsp,
        SettingsRoute.Compiler,
        SettingsRoute.Project,
        SettingsRoute.Storage,
        SettingsRoute.StorageCleanup,
        SettingsRoute.Terminal,
        SettingsRoute.Ai,
        SettingsRoute.Git,
        SettingsRoute.Appearance,
        SettingsRoute.Keyboard,
        SettingsRoute.Permissions,
        SettingsRoute.Plugins,
        SettingsRoute.Packages,
        SettingsRoute.PluginMarketplace,
        SettingsRoute.PluginLog,
        SettingsRoute.Help,
        SettingsRoute.Developer,
        SettingsRoute.Donation,
        SettingsRoute.About
    ).associateBy(SettingsRoute::route)

    fun buildStartIntent(
        context: Context,
        initialRoute: SettingsRoute? = null,
        initialHelpDocumentId: String? = null,
        initialPluginDetailId: String? = null,
        initialPackageSearchQuery: String? = null,
    ): Intent = Intent(context, SettingsActivity::class.java).apply {
        if (context !is Activity) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        initialRoute?.let { putExtra(SettingsActivity.EXTRA_INITIAL_ROUTE, it.route) }
        initialHelpDocumentId
            ?.takeUnless { it.isBlank() }
            ?.let { putExtra(SettingsActivity.EXTRA_INITIAL_HELP_DOCUMENT_ID, it) }
        initialPluginDetailId
            ?.takeUnless { it.isBlank() }
            ?.let { putExtra(SettingsActivity.EXTRA_INITIAL_PLUGIN_DETAIL_ID, it) }
        initialPackageSearchQuery
            ?.takeUnless { it.isBlank() }
            ?.let { putExtra(SettingsActivity.EXTRA_INITIAL_PACKAGE_SEARCH_QUERY, it) }
    }

    fun extractInitialRouteId(intent: Intent): String? = intent.getStringExtra(SettingsActivity.EXTRA_INITIAL_ROUTE)
        ?.takeUnless { it.isBlank() }

    fun extractInitialHelpDocumentId(intent: Intent): String? = intent.getStringExtra(SettingsActivity.EXTRA_INITIAL_HELP_DOCUMENT_ID)
        ?.takeUnless { it.isBlank() }

    fun extractInitialPluginDetailId(intent: Intent): String? = intent.getStringExtra(SettingsActivity.EXTRA_INITIAL_PLUGIN_DETAIL_ID)
        ?.takeUnless { it.isBlank() }

    fun extractInitialPackageSearchQuery(intent: Intent): String? = intent.getStringExtra(
        SettingsActivity.EXTRA_INITIAL_PACKAGE_SEARCH_QUERY
    )?.takeUnless { it.isBlank() }
        ?: PackageManagerNavigation.extractInitialSearchQuery(intent)

    fun resolveInitialRoute(routeId: String?): SettingsRoute = routeId?.takeUnless { it.isBlank() }?.let(initialRoutes::get) ?: SettingsRoute.Root

    fun resolveInitialRoute(intent: Intent): SettingsRoute = if (
        PackageManagerNavigation.isPackageManagerIntent(intent)
    ) {
        SettingsRoute.Packages
    } else {
        resolveInitialRoute(extractInitialRouteId(intent))
    }
}

internal data class SettingsNavigationState(
    val currentRoute: SettingsRoute,
    val routeStack: List<SettingsRoute>
)

internal data class SettingsBackNavigationResult(
    val currentRoute: SettingsRoute? = null,
    val routeStack: List<SettingsRoute>,
    val shouldFinish: Boolean
)

internal object SettingsActivityNavigationSupport {
    val stateSaver = listSaver<SettingsNavigationState, String>(
        save = { state -> listOf(state.currentRoute.route) + state.routeStack.map(SettingsRoute::route) },
        restore = { routes ->
            SettingsNavigationState(
                currentRoute = SettingsActivitySupport.resolveInitialRoute(routes.firstOrNull()),
                routeStack = routes.drop(1).map(SettingsActivitySupport::resolveInitialRoute),
            )
        },
    )

    fun navigateTo(
        currentRoute: SettingsRoute,
        routeStack: List<SettingsRoute>,
        targetRoute: SettingsRoute
    ): SettingsNavigationState = SettingsNavigationState(
        currentRoute = targetRoute,
        routeStack = routeStack + currentRoute
    )

    fun navigateBack(routeStack: List<SettingsRoute>): SettingsBackNavigationResult {
        if (routeStack.isEmpty()) {
            return SettingsBackNavigationResult(
                routeStack = emptyList(),
                shouldFinish = true
            )
        }

        return SettingsBackNavigationResult(
            currentRoute = routeStack.last(),
            routeStack = routeStack.dropLast(1),
            shouldFinish = false
        )
    }
}

/**
 * 设置界面 Activity（纯 Compose 实现）。
 *
 * 使用 Compose 导航管理设置页面的层级结构。
 */
class SettingsActivity :
    ComponentActivity(),
    KoinComponent {

    companion object {
        private const val TAG = "SettingsActivity"
        const val EXTRA_INITIAL_ROUTE = "extra_initial_route"
        const val EXTRA_INITIAL_HELP_DOCUMENT_ID = "extra_initial_help_document_id"
        const val EXTRA_INITIAL_PLUGIN_DETAIL_ID = "extra_initial_plugin_detail_id"
        const val EXTRA_INITIAL_PACKAGE_SEARCH_QUERY = "extra_initial_package_search_query"
        const val EXTRA_INSTALLED_PACKAGES_ONLY = "extra_installed_packages_only"
        const val EXTRA_PROJECT_ROOT = "extra_project_root"

        fun start(
            context: Context,
            initialRoute: SettingsRoute? = null,
            initialHelpDocumentId: String? = null,
        ) {
            context.startActivity(
                SettingsActivitySupport.buildStartIntent(
                    context = context,
                    initialRoute = initialRoute,
                    initialHelpDocumentId = initialHelpDocumentId,
                )
            )
        }

        fun startPluginDetail(context: Context, pluginId: String) {
            context.startActivity(
                SettingsActivitySupport.buildStartIntent(
                    context = context,
                    initialRoute = SettingsRoute.Plugins,
                    initialPluginDetailId = pluginId,
                )
            )
        }

        fun startPackages(context: Context, searchQuery: String? = null) {
            context.startActivity(
                SettingsActivitySupport.buildStartIntent(
                    context = context,
                    initialRoute = SettingsRoute.Packages,
                    initialPackageSearchQuery = searchQuery,
                )
            )
        }

        fun startInstalledPackages(context: Context) {
            context.startActivity(
                SettingsActivitySupport.buildStartIntent(context, SettingsRoute.Packages)
                    .putExtra(EXTRA_INSTALLED_PACKAGES_ONLY, true)
            )
        }

        /**
         * 从项目列表菜单进入"指定项目"的项目设置页。
         *
         * 不会触发 IProjectSession.openProject —— 目标项目的元数据通过
         * [EXTRA_PROJECT_ROOT] 传给 SettingsViewModel，直接读写 ProjectMetadataStore。
         * 原会话项目（若有）不受影响。
         */
        fun startForProject(context: Context, projectRootPath: String) {
            val intent = SettingsActivitySupport
                .buildStartIntent(context, SettingsRoute.Project)
                .putExtra(EXTRA_PROJECT_ROOT, projectRootPath)
            context.startActivity(intent)
        }
    }

    private val settingsViewModel: SettingsViewModel by koinViewModel()
    private val helpViewModel: HelpViewModel by koinViewModel()

    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.applyTheme() // 应用系统级主题设置
        super.onCreate(savedInstanceState)

        // 设置沉浸式状态栏（与 MainPortalActivity 保持一致）
        immersionBar {
            transparentStatusBar()
            statusBarDarkFont(!Prefs.useDarkMode)
            navigationBarColor(android.R.color.transparent)
            navigationBarDarkIcon(!Prefs.useDarkMode)
        }

        // 若从项目列表菜单进入，绑定目标项目根路径；否则走默认（使用当前会话项目）
        val targetProjectRoot = intent.getStringExtra(EXTRA_PROJECT_ROOT)?.takeUnless { it.isBlank() }
        val initialHelpDocumentId = SettingsActivitySupport.extractInitialHelpDocumentId(intent)
        val initialPluginDetailId = SettingsActivitySupport.extractInitialPluginDetailId(intent)
        val initialPackageSearchQuery = SettingsActivitySupport.extractInitialPackageSearchQuery(intent)
        settingsViewModel.setTargetProjectRoot(targetProjectRoot)
        initialHelpDocumentId?.let(helpViewModel::selectDocumentById)

        val configManager: IConfigManager = get()
        val pluginLogManager = PluginLogManager.getInstance(applicationContext)
        val pluginManager = PluginManager.getInstance(applicationContext)
        Timber.tag(TAG).i(
            "Using PluginManager instance=%s",
            pluginManager.instanceId
        )
        pluginLogManager.info(
            PluginHostLogSources.Settings,
            "SettingsActivity using PluginManager instance=${pluginManager.instanceId}"
        )
        val themeRegistry: EditorThemeIndex = get()
        val lspPluginManager: LspPluginManager? = getKoin().getOrNull()
        setContent {
            TinaIDETheme {
                val initialRoute = SettingsActivitySupport.resolveInitialRoute(intent)
                var navigationState by rememberSaveable(stateSaver = SettingsActivityNavigationSupport.stateSaver) {
                    mutableStateOf(SettingsNavigationState(initialRoute, emptyList()))
                }
                val currentRoute = navigationState.currentRoute
                val navigateBack: () -> Unit = {
                    val result = SettingsActivityNavigationSupport.navigateBack(navigationState.routeStack)
                    if (result.shouldFinish) {
                        finish()
                    } else {
                        navigationState = SettingsNavigationState(
                            currentRoute = checkNotNull(result.currentRoute),
                            routeStack = result.routeStack,
                        )
                    }
                }
                val navigateTo: (SettingsRoute) -> Unit = { route ->
                    navigationState = SettingsActivityNavigationSupport.navigateTo(
                        currentRoute = navigationState.currentRoute,
                        routeStack = navigationState.routeStack,
                        targetRoute = route,
                    )
                }

                // 处理系统返回手势
                BackHandler(enabled = navigationState.routeStack.isNotEmpty(), onBack = navigateBack)

                SettingsScreen(
                    currentRoute = currentRoute,
                    settingsViewModel = settingsViewModel,
                    pluginManager = pluginManager,
                    themeRegistry = themeRegistry,
                    lspPluginManager = lspPluginManager,
                    initialPluginIdForDetail = initialPluginDetailId,
                    onNavigateBack = navigateBack,
                    onNavigateTo = navigateTo,
                    helpContent = { onBack ->
                        HelpScreen(
                            viewModel = helpViewModel,
                            onNavigateBack = onBack,
                            onCreatePluginProject = {
                                startActivity(
                                    NewProjectWizardActivity.createPluginProjectIntent(this@SettingsActivity)
                                )
                            },
                            onOpenPluginSettings = {
                                navigateTo(SettingsRoute.Plugins)
                            },
                        )
                    },
                    packagesContent = { onBack ->
                        PackageManagerScreen(
                            onNavigateBack = onBack,
                            initialSearchQuery = initialPackageSearchQuery,
                            installedOnly = intent.getBooleanExtra(EXTRA_INSTALLED_PACKAGES_ONLY, false),
                        )
                    },
                    aiSettingsContent = { onBack ->
                        TinaAiSettingsPane(
                            onNavigateBack = onBack
                        )
                    },
                    onNavigateToDependencyInstall = {
                        startActivity(DependencyInstallActivity.createIntent(this@SettingsActivity))
                    },
                    onNavigateToInstallLog = {
                        startActivity(Intent(this@SettingsActivity, InstallLogActivity::class.java))
                    },
                    onNavigateToPRootLog = {
                        startActivity(Intent(this@SettingsActivity, PRootLogActivity::class.java))
                    },
                    onNavigateToLicenses = {
                        startActivity(Intent(this@SettingsActivity, OpenSourceLicensesActivity::class.java))
                    }
                )
            }
        }
    }

}
