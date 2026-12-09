package com.wuxianggujun.tinaide.ui.compose.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.git.GitStatus
import com.wuxianggujun.tinaide.core.i18n.Strings
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = Application::class)
class DrawerGitPanelErrorTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun readErrorOffersRetryAndWaitsForSuccessfulCheckBeforeOfferingInit() {
        val context = RuntimeEnvironment.getApplication()
        val errorMessage = "Cannot read repository index"
        val error = mutableStateOf<String?>(errorMessage)
        val loading = mutableStateOf(false)
        var retries = 0
        var initializations = 0
        composeRule.setContent {
            MaterialTheme {
                DrawerGitPanelContent(
                    status = GitStatus.NOT_A_REPOSITORY,
                    error = error.value,
                    isLoading = loading.value,
                    onRefresh = {
                        retries++
                        error.value = null
                        loading.value = true
                    },
                    onStageFile = {},
                    onUnstageFile = {},
                    onDiscardChanges = {},
                    onFileClick = {},
                    onInitRepository = { initializations++ },
                )
            }
        }

        val initText = context.getString(Strings.git_init)
        composeRule.onNodeWithText(errorMessage).assertIsDisplayed()
        composeRule.onNodeWithText(initText).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(Strings.btn_retry)).performClick()
        composeRule.onNodeWithText(errorMessage).assertDoesNotExist()
        composeRule.onNodeWithText(initText).assertDoesNotExist()
        composeRule.runOnIdle {
            assertThat(retries).isEqualTo(1)
            assertThat(initializations).isEqualTo(0)
            loading.value = false
        }
        composeRule.onNodeWithText(initText).assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertThat(initializations).isEqualTo(1) }
    }
}
