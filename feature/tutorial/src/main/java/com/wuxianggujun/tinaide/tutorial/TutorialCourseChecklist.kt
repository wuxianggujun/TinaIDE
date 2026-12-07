package com.wuxianggujun.tinaide.tutorial

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.tutorial.data.CoursePracticeCheck
import com.wuxianggujun.tinaide.tutorial.data.TutorialCourseStep
import com.wuxianggujun.tinaide.ui.compose.components.TinaCard

@Composable
fun TutorialCourseChecklist(
    step: TutorialCourseStep,
    checkedItems: Set<CoursePracticeCheck>,
    isStepCompleted: Boolean,
    onCheckChanged: (CoursePracticeCheck, Boolean) -> Unit,
) {
    TinaCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(Strings.tutorial_course_practice_title), style = MaterialTheme.typography.titleMedium)
            Text(
                text = stringResource(Strings.tutorial_course_practice_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            step.practiceChecks.forEach { check ->
                val checked = check in checkedItems
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("tutorial-practice-${step.id}-${check.name}")
                        .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onCheckChanged(check, it) }),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = checked, onCheckedChange = null)
                    Text(stringResource(check.titleRes), style = MaterialTheme.typography.bodyMedium)
                }
            }

            val statusRes = if (isStepCompleted) Strings.tutorial_course_chapter_completed
                else Strings.tutorial_course_practice_incomplete
            Text(
                text = stringResource(Strings.tutorial_course_practice_assessment_status, stringResource(statusRes)),
                style = MaterialTheme.typography.labelMedium,
                color = if (isStepCompleted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
