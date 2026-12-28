package com.universalmedialibrary.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ConfirmationDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `ConfirmationDialog displays impact details and gates confirm action`() {
        var confirmed = false
        var dismissed = false

        composeRule.setContent {
            MaterialTheme {
                ConfirmationDialog(
                    title = "Delete server?",
                    message = "Remove \"Home Jellyfin\" from your configured media servers?",
                    confirmLabel = "Delete server",
                    dismissLabel = "Cancel",
                    impactDetails = listOf(
                        "Server: Home Jellyfin",
                        "URL: https://jellyfin.local:8096"
                    ),
                    onConfirm = { confirmed = true },
                    onDismiss = { dismissed = true }
                )
            }
        }

        composeRule.onNodeWithText("Delete server?").assertIsDisplayed()
        composeRule.onNodeWithText("Server: Home Jellyfin").assertIsDisplayed()
        composeRule.onNodeWithText("URL: https://jellyfin.local:8096").assertIsDisplayed()

        composeRule.onNodeWithText("Cancel").performClick()
        assertThat(dismissed).isTrue()
        assertThat(confirmed).isFalse()

        composeRule.onNodeWithText("Delete server").performClick()
        assertThat(confirmed).isTrue()
    }
}
