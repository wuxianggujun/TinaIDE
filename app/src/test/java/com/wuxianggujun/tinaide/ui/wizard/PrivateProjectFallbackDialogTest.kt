package com.wuxianggujun.tinaide.ui.wizard

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.i18n.Strings
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class PrivateProjectFallbackDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun confirmSelectsPrivateOnlyAfterExplicitChoice() = checkChoice(confirm = true)

    @Test fun cancelDoesNotSwitchDestination() = checkChoice(confirm = false)

    private fun checkChoice(confirm: Boolean) {
        val context = RuntimeEnvironment.getApplication()
        var confirmations = 0
        var dismissals = 0
        compose.setContent {
            MaterialTheme {
                PrivateProjectFallbackDialog(onUsePrivate = { confirmations++ }, onDismiss = { dismissals++ })
            }
        }
        compose.onNodeWithText(context.getString(Strings.project_private_fallback_message)).assertIsDisplayed()
        compose.runOnIdle {
            assertThat(confirmations).isEqualTo(0)
            assertThat(dismissals).isEqualTo(0)
        }
        val action = if (confirm) Strings.project_private_fallback_confirm else Strings.btn_cancel
        compose.onNodeWithText(context.getString(action)).performClick()
        compose.runOnIdle {
            assertThat(confirmations).isEqualTo(if (confirm) 1 else 0)
            assertThat(dismissals).isEqualTo(if (confirm) 0 else 1)
        }
    }
}
