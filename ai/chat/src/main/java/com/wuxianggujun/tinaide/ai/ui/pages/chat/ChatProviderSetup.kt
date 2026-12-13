package com.wuxianggujun.tinaide.ai.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Brain02
import com.wuxianggujun.tinaide.ai.R
import com.wuxianggujun.tinaide.ai.ui.components.ai.ModelListSheet
import com.wuxianggujun.tinaide.ai.ui.components.ai.rememberModelListState

/** Keeps initial setup in the available chat viewport, including short landscape panes. */
@Composable
internal fun ChatPageLayout(
    setupRequired: Boolean,
    hasMessages: Boolean,
    topBar: @Composable () -> Unit,
    inputBar: @Composable () -> Unit,
    setupContent: @Composable (compact: Boolean) -> Unit,
    messages: @Composable (PaddingValues) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = topBar,
        bottomBar = {
            if (!setupRequired) inputBar()
        },
        containerColor = Color.Transparent,
    ) { padding ->
        when {
            setupRequired && hasMessages -> {
                Box(Modifier.fillMaxSize()) {
                    messages(padding)
                    BoxWithConstraints(
                        modifier = Modifier.fillMaxSize().padding(padding).testTag("chat_setup_viewport"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            tonalElevation = 3.dp,
                        ) {
                            setupContent(maxHeight < 280.dp)
                        }
                    }
                }
            }
            setupRequired -> {
                BoxWithConstraints(
                    modifier = Modifier.fillMaxSize().padding(padding).testTag("chat_setup_viewport"),
                    contentAlignment = Alignment.Center,
                ) {
                    setupContent(maxHeight < 280.dp)
                }
            }
            else -> messages(padding)
        }
    }
}

@Composable
internal fun ChatProviderSetup(
    needsProviderConfiguration: Boolean,
    providers: List<ProviderSetting>,
    onConfigureProvider: () -> Unit,
    onSelectModel: (Model) -> Unit,
    compact: Boolean,
) {
    val modelList = rememberModelListState(modelId = null, providers = providers, type = ModelType.CHAT)
    Column(
        modifier = Modifier
            .widthIn(max = 360.dp)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = if (compact) 12.dp else 24.dp)
            .testTag("chat_provider_setup"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!compact) {
            Icon(
                imageVector = HugeIcons.Brain02,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = stringResource(
                    if (needsProviderConfiguration) R.string.chat_provider_setup_title else R.string.chat_model_setup_title
                ),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
        }
        Text(
            text = stringResource(
                if (needsProviderConfiguration) R.string.chat_provider_not_configured else R.string.chat_model_not_selected
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(
            onClick = { if (needsProviderConfiguration) onConfigureProvider() else modelList.open() },
            modifier = Modifier.testTag("chat_setup_action"),
        ) {
            Text(
                stringResource(
                    if (needsProviderConfiguration) R.string.chat_provider_configure else R.string.model_list_select_model
                )
            )
        }
    }
    ModelListSheet(state = modelList, onSelect = onSelectModel)
}
