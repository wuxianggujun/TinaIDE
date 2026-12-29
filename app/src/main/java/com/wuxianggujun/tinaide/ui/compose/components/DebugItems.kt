package com.wuxianggujun.tinaide.ui.compose.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.LastPage
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wuxianggujun.tinaide.core.debug.DebugArrayPage
import com.wuxianggujun.tinaide.core.i18n.Strings

@Composable
internal fun VariableItem(
    variable: DebugVariable,
    onClick: () -> Unit,
    expanded: Boolean,
    onToggle: () -> Unit,
    onArrayPage: ((Int) -> Unit)?,
    onGoToIndex: () -> Unit,
    highlighted: Boolean,
    modifier: Modifier = Modifier
) {
    DebugListItemCard(
        onClick = onClick,
        selected = highlighted,
        modifier = if (highlighted) modifier.semantics { selected = true } else modifier,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (variable.children.isNotEmpty()) {
                    IconButton(onClick = onToggle, modifier = Modifier.size(36.dp)) {
                        Icon(
                            if (expanded) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            stringResource(if (expanded) Strings.debug_variable_collapse else Strings.debug_variable_expand),
                        )
                    }
                }
                Text(
                    text = variable.name,
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (variable.type.isBlank()) Modifier.weight(1f) else Modifier.weight(0.56f),
                )
                if (variable.type.isNotBlank()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = variable.type,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(0.44f),
                    )
                }
            }
            val page = variable.arrayPage
            Text(
                text = if (page == null) variable.value else stringResource(Strings.debug_array_range, page.first, page.last, page.total),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            if (expanded && page != null) ArrayPageButtons(page, onArrayPage, onGoToIndex)
        }
    }
}

@Composable
private fun ArrayPageButtons(page: DebugArrayPage, onPage: ((Int) -> Unit)?, onGoToIndex: () -> Unit) {
    @Composable
    fun PageButton(icon: ImageVector, label: Int, first: Int, iconModifier: Modifier = Modifier) {
        IconButton(
            onClick = { onPage?.invoke(first) },
            enabled = onPage != null && first != page.first && first in 0 until page.total,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(icon, stringResource(label), iconModifier.size(20.dp))
        }
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Material provides an auto-mirrored LastPage only. Reflect it to keep both ends RTL-aware.
        PageButton(Icons.AutoMirrored.Filled.LastPage, Strings.debug_array_first, 0, Modifier.scale(-1f, 1f))
        PageButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, Strings.debug_array_previous, page.first - page.pageSize)
        TinaTextButton(
            text = stringResource(Strings.btn_goto),
            enabled = onPage != null,
            onClick = onGoToIndex,
            contentPadding = PaddingValues(horizontal = 4.dp),
        )
        PageButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, Strings.debug_array_next, page.last + 1)
        PageButton(Icons.AutoMirrored.Filled.LastPage, Strings.debug_array_last, page.lastPageStart)
    }
}

@Composable
internal fun StackFrameItem(
    frame: StackFrame,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSelected: Boolean? = null,
) {
    DebugListItemCard(
        onClick = onClick,
        modifier = if (isSelected != null) modifier.semantics { selected = isSelected } else modifier,
        selected = isSelected == true,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "#${frame.id}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    modifier = Modifier.width(28.dp)
                )
                Text(
                    text = frame.name,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            if (frame.file.isNotBlank() && frame.line > 0) {
                Text(
                    text = "${frame.file.substringAfterLast('/')}:${frame.line}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 28.dp),
                )
            }
        }
    }
}

@Composable
internal fun BreakpointItem(
    breakpoint: BreakpointInfo,
    onClick: () -> Unit,
    onToggle: () -> Unit,
    onRemove: () -> Unit,
    onConfigure: (String?, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var editing by remember(breakpoint.id) { mutableStateOf(false) }
    if (editing) {
        DebugExpressionDialog(breakpoint, onDismiss = { editing = false }) { expression, ignored ->
            onConfigure(expression.ifBlank { null }, ignored)
            editing = false
        }
    }
    DebugListItemCard(
        onClick = onClick,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.material3.Checkbox(
                checked = breakpoint.enabled,
                onCheckedChange = { onToggle() },
                modifier = Modifier.size(40.dp),
            )

            Spacer(modifier = Modifier.width(8.dp))

            Column(Modifier.weight(1f)) {
                val status = when {
                    !breakpoint.enabled -> Strings.debug_breakpoint_disabled
                    !breakpoint.verified -> Strings.debug_breakpoint_pending
                    else -> Strings.debug_breakpoint_verified
                }
                Text(
                    stringResource(status, "${breakpoint.file.substringAfterLast('/')}:${breakpoint.line + 1}"),
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(Strings.debug_breakpoint_counts, breakpoint.hitCount, breakpoint.ignoreCount),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                breakpoint.condition?.let {
                    Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = { editing = true }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Edit, stringResource(Strings.debug_breakpoint_edit), Modifier.size(18.dp))
            }

            Spacer(modifier = Modifier.width(8.dp))

            TinaPanelSegmentButton(
                onClick = onRemove,
                modifier = Modifier.size(28.dp),
                minHeight = 28.dp,
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                contentPadding = PaddingValues(0.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(Strings.content_desc_delete),
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun DebugListItemCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    content: @Composable () -> Unit
) {
    TinaDialogSelectableCard(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
        unselectedColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.16f),
        unselectedBorder = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f)
        )
    ) {
        content()
    }
}
