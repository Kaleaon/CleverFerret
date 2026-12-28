package com.universalmedialibrary.ui.modern.opds

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.universalmedialibrary.services.opds.OPDSEntry
import com.universalmedialibrary.services.opds.OPDSFeed
import com.universalmedialibrary.ui.modern.theme.CFTheme
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class ModernOPDSBrowserScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val sampleEntry = UiOpdsEntry(
        id = "entry-1",
        title = "Pride and Prejudice",
        author = "Jane Austen",
        kind = OpdsEntryKind.Item,
        downloadable = true,
        tint = Color.Blue,
    )

    @Test
    fun genuineEmptyFeed_displaysEmptyStateWithoutRetry() {
        val state = ModernOpdsUiState(
            catalogTitle = "Standard Ebooks",
            crumbs = emptyList(),
            entries = emptyList(),
            isLoading = false,
            errorMessage = null,
        )

        composeTestRule.setContent {
            CFTheme {
                ModernOPDSBrowserScreen(
                    state = state,
                    onBack = {},
                    onSearch = {},
                    onJumpCrumb = {},
                    onOpenFolder = {},
                    onDownload = {},
                    onLoadMore = {},
                    onRetry = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Empty feed").assertIsDisplayed()
        composeTestRule.onNodeWithText("Failed to load feed").assertDoesNotExist()
        composeTestRule.onNodeWithText("Retry").assertDoesNotExist()
    }

    @Test
    fun failedFeedWithEmptyEntries_displaysErrorMessageAndTriggersRetry() {
        var retryClicks = 0
        val errorText = "Authentication required (HTTP 401)."
        val state = ModernOpdsUiState(
            catalogTitle = "Private Calibre",
            crumbs = emptyList(),
            entries = emptyList(),
            isLoading = false,
            errorMessage = errorText,
        )

        composeTestRule.setContent {
            CFTheme {
                ModernOPDSBrowserScreen(
                    state = state,
                    onBack = {},
                    onSearch = {},
                    onJumpCrumb = {},
                    onOpenFolder = {},
                    onDownload = {},
                    onLoadMore = {},
                    onRetry = { retryClicks++ },
                )
            }
        }

        composeTestRule.onNodeWithText("Failed to load feed").assertIsDisplayed()
        composeTestRule.onNodeWithText(errorText).assertIsDisplayed()
        composeTestRule.onNodeWithText("Empty feed").assertDoesNotExist()

        composeTestRule.onNodeWithText("Retry").assertIsDisplayed().performClick()
        assertEquals(1, retryClicks)
    }

    @Test
    fun failedFeedWithoutRetryCallback_displaysErrorWithoutRetryButton() {
        val errorText = "Unable to reach OPDS server."
        val state = ModernOpdsUiState(
            catalogTitle = "Project Gutenberg",
            crumbs = emptyList(),
            entries = emptyList(),
            isLoading = false,
            errorMessage = errorText,
        )

        composeTestRule.setContent {
            CFTheme {
                ModernOPDSBrowserScreen(
                    state = state,
                    onBack = {},
                    onSearch = {},
                    onJumpCrumb = {},
                    onOpenFolder = {},
                    onDownload = {},
                    onLoadMore = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Failed to load feed").assertIsDisplayed()
        composeTestRule.onNodeWithText(errorText).assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").assertDoesNotExist()
    }

    @Test
    fun paginationErrorWithExistingEntries_keepsEntriesVisibleAndShowsRetrySnackbar() {
        var retryClicks = 0
        val errorText = "Connection timed out loading next page."
        val state = ModernOpdsUiState(
            catalogTitle = "Standard Ebooks",
            crumbs = emptyList(),
            entries = listOf(sampleEntry),
            isLoading = false,
            canLoadMore = true,
            errorMessage = errorText,
        )

        composeTestRule.setContent {
            CFTheme {
                ModernOPDSBrowserScreen(
                    state = state,
                    onBack = {},
                    onSearch = {},
                    onJumpCrumb = {},
                    onOpenFolder = {},
                    onDownload = {},
                    onLoadMore = {},
                    onRetry = { retryClicks++ },
                )
            }
        }

        composeTestRule.onNodeWithText("Pride and Prejudice").assertIsDisplayed()
        composeTestRule.onNodeWithText("Failed to load feed").assertDoesNotExist()
        composeTestRule.onNodeWithText(errorText).assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").assertIsDisplayed().performClick()
        assertEquals(1, retryClicks)
    }

    @Test
    fun retryRecovery_clearsErrorAndDisplaysLoadedEntries() {
        var uiState by mutableStateOf(
            ModernOpdsUiState(
                catalogTitle = "Standard Ebooks",
                crumbs = emptyList(),
                entries = emptyList(),
                isLoading = false,
                errorMessage = "Network unreachable",
            )
        )

        composeTestRule.setContent {
            CFTheme {
                ModernOPDSBrowserScreen(
                    state = uiState,
                    onBack = {},
                    onSearch = {},
                    onJumpCrumb = {},
                    onOpenFolder = {},
                    onDownload = {},
                    onLoadMore = {},
                    onRetry = {
                        uiState = uiState.withFeedLoaded(listOf(sampleEntry))
                    },
                )
            }
        }

        composeTestRule.onNodeWithText("Network unreachable").assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Pride and Prejudice").assertIsDisplayed()
        composeTestRule.onNodeWithText("Failed to load feed").assertDoesNotExist()
        composeTestRule.onNodeWithText("Network unreachable").assertDoesNotExist()
    }

    @Test
    fun loadFeedWithErrorHandling_capturesResultFailureAndClearsOnRetry() = runTest {
        val initial = ModernOpdsUiState(
            catalogTitle = "Standard Ebooks",
            crumbs = emptyList(),
            entries = emptyList(),
            isLoading = true,
        )

        val failed = initial.loadFeedWithErrorHandling(
            loader = { Result.failure(IllegalStateException("Authentication required (HTTP 401).")) },
            entryMapper = { entry ->
                UiOpdsEntry(
                    id = entry.id ?: entry.title,
                    title = entry.title,
                    kind = OpdsEntryKind.Item,
                    tint = Color.Blue,
                )
            },
        )

        assertFalse(failed.isLoading)
        assertTrue(failed.entries.isEmpty())
        assertEquals("Authentication required (HTTP 401).", failed.errorMessage)

        val recovered = failed.loadFeedWithErrorHandling(
            loader = {
                Result.success(
                    OPDSFeed(
                        title = "Standard Ebooks",
                        entries = listOf(OPDSEntry(id = "book-1", title = "Moby Dick")),
                    )
                )
            },
            entryMapper = { entry ->
                UiOpdsEntry(
                    id = entry.id ?: entry.title,
                    title = entry.title,
                    kind = OpdsEntryKind.Item,
                    tint = Color.Blue,
                )
            },
        )

        assertFalse(recovered.isLoading)
        assertNull(recovered.errorMessage)
        assertEquals(listOf("Moby Dick"), recovered.entries.map { it.title })
    }

    @Test
    fun loadFeedWithErrorHandling_catchesThrownExceptionAndFallsBackOnBlankMessage() = runTest {
        val initial = ModernOpdsUiState(
            catalogTitle = "Standard Ebooks",
            crumbs = emptyList(),
            entries = listOf(sampleEntry),
            isLoading = true,
        )

        val failed = initial.loadFeedWithErrorHandling(
            loader = { throw IOException("") },
            entryMapper = { entry ->
                UiOpdsEntry(
                    id = entry.id ?: entry.title,
                    title = entry.title,
                    kind = OpdsEntryKind.Item,
                    tint = Color.Blue,
                )
            },
        )

        assertFalse(failed.isLoading)
        assertEquals(listOf(sampleEntry), failed.entries)
        assertEquals("Unable to load OPDS feed.", failed.errorMessage)
    }
}
