package com.wuxianggujun.tinaide.ui.compose.components.editor

import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wuxianggujun.tinaide.MainActivity
import com.wuxianggujun.tinaide.core.i18n.Drawables
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.file.IProjectContext
import com.wuxianggujun.tinaide.project.ProjectListItem
import com.wuxianggujun.tinaide.ui.ProjectManagerViewModel
import com.wuxianggujun.tinaide.ui.compose.icons.rememberTinaPainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

internal fun List<ProjectListItem>.recentlyOpened(): List<ProjectListItem> =
    filter { (it.lastOpenedAt ?: 0L) > 0L }.sortedByDescending { it.lastOpenedAt }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecentProjectsSheet(onDismiss: () -> Unit, onCurrentProject: () -> Unit) {
    val activity = LocalActivity.current ?: return
    val projects: IProjectContext = koinInject()
    val model: ProjectManagerViewModel = koinViewModel()
    val entries by model.projects.collectAsStateWithLifecycle()
    val loading by model.isRefreshing.collectAsStateWithLifecycle()
    val recent = remember(entries) { entries.recentlyOpened() }
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(model) { model.reloadProjects() }
    ModalBottomSheet(
        onDismissRequest = { if (!opening) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !opening }),
    ) {
        Text(stringResource(Strings.section_recent_projects), Modifier.padding(horizontal = 24.dp),
            style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(12.dp))
        if (loading || opening) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed) Text(stringResource(Strings.editor_recent_failed), Modifier.padding(20.dp), color = MaterialTheme.colorScheme.error)
        if (!loading && recent.isEmpty()) Text(stringResource(Strings.editor_recent_empty), Modifier.padding(24.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(recent, key = { it.dir.absolutePath }) { entry ->
                ListItem(
                    headlineContent = { Text(entry.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(entry.dir.absolutePath, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    leadingContent = { Icon(rememberTinaPainter(Drawables.ic_folder_open_outline), null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable(enabled = !opening) {
                        if (opening) return@clickable
                        if (entry.dir.absolutePath == projects.getCurrentProject()?.rootPath) {
                            onDismiss()
                            onCurrentProject()
                            return@clickable
                        }
                        opening = true
                        failed = false
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { model.openProject(entry.dir) }
                            if (result.isSuccess) {
                                // Create fresh editor state, just like entering from the portal.
                                activity.startActivity(Intent(activity, MainActivity::class.java))
                                activity.finish()
                            } else {
                                opening = false
                                failed = true
                                model.reloadProjects()
                            }
                        }
                    },
                )
            }
        }
    }
}
