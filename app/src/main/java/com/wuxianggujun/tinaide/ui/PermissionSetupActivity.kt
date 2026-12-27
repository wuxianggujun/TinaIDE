package com.wuxianggujun.tinaide.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wuxianggujun.tinaide.core.config.Prefs
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.startup.StartupFlowManager
import com.wuxianggujun.tinaide.storage.StorageManager
import com.wuxianggujun.tinaide.ui.compose.components.TinaPrimaryButtonLarge
import com.wuxianggujun.tinaide.ui.compose.components.TinaTopBar
import com.wuxianggujun.tinaide.ui.compose.screens.settings.sections.AppPermissionsSection
import com.wuxianggujun.tinaide.ui.theme.TinaIDETheme
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

class PermissionSetupActivity : ComponentActivity(), KoinComponent {
    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.applyTheme()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val startup = StartupFlowManager(this, get())
        val storageManager = get<StorageManager>()
        setContent {
            TinaIDETheme {
                PermissionSetupScreen(storageManager) {
                    if (!isFinishing) {
                        startActivity(startup.completePermissionSetup())
                        finish()
                    }
                }
            }
        }
    }
}

@Composable
internal fun PermissionSetupScreen(storageManager: StorageManager, onContinue: () -> Unit) {
    Scaffold(
        topBar = { TinaTopBar(title = stringResource(Strings.settings_app_permissions)) },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(Strings.permission_setup_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
                AppPermissionsSection(storageManager)
            }
            TinaPrimaryButtonLarge(
                text = stringResource(Strings.permission_setup_continue),
                onClick = onContinue,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}
