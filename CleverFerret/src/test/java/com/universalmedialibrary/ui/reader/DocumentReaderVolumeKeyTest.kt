package com.universalmedialibrary.ui.reader

import android.net.Uri
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [33])
class DocumentReaderVolumeKeyTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun calculateTextPageScrollStep_usesViewportFractionWhenPositive() {
        assertEquals(850, calculateTextPageScrollStep(1000))
        assertEquals(1, calculateTextPageScrollStep(1))
    }

    @Test
    fun calculateTextPageScrollStep_fallsBackToDefaultWhenViewportNotMeasured() {
        assertEquals(600, calculateTextPageScrollStep(0))
        assertEquals(600, calculateTextPageScrollStep(-10))
    }

    @Test
    fun documentReaderScreen_installsVolumeKeyInterceptorAndPreservesTopBar() {
        val tempFile = File.createTempFile("doc_volume_test_", ".txt").apply {
            writeText((1..200).joinToString("\n") { "Line $it of sample document content" })
            deleteOnExit()
        }
        var backClicked = false

        composeTestRule.setContent {
            DocumentReaderScreen(
                uriString = Uri.fromFile(tempFile).toString(),
                fileName = tempFile.name,
                onBack = { backClicked = true }
            )
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(tempFile.name).assertIsDisplayed()

        val windowCallback = composeTestRule.activity.window.callback
        assertTrue(
            "Expected UnifiedReaderScaffold to install VolumeKeyInterceptorWindowCallback",
            windowCallback is VolumeKeyInterceptorWindowCallback
        )

        val volumeDownConsumed = windowCallback.dispatchKeyEvent(
            KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN)
        )
        assertTrue("Expected VOLUME_DOWN to be intercepted by UnifiedReaderScaffold", volumeDownConsumed)

        val volumeUpConsumed = windowCallback.dispatchKeyEvent(
            KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP)
        )
        assertTrue("Expected VOLUME_UP to be intercepted by UnifiedReaderScaffold", volumeUpConsumed)

        composeTestRule.onNodeWithContentDescription("Back").performClick()
        assertTrue("Expected top bar back button to remain functional", backClicked)
    }

    @Test
    fun pdfReaderView_registersPageNavigationCallbacks() {
        val invalidUri = Uri.parse("content://nonexistent.authority/sample.pdf")
        var registeredNext: (() -> Unit)? = null
        var registeredPrevious: (() -> Unit)? = null

        composeTestRule.setContent {
            PdfReaderView(
                uri = invalidUri,
                onRegisterPageNavigation = { onNext, onPrevious ->
                    registeredNext = onNext
                    registeredPrevious = onPrevious
                }
            )
        }

        composeTestRule.waitForIdle()
        assertNotNull("Expected next page callback to be registered", registeredNext)
        assertNotNull("Expected previous page callback to be registered", registeredPrevious)

        // Calling navigation callbacks at boundary (pageCount = 0) should safely no-op without throwing
        registeredNext?.invoke()
        registeredPrevious?.invoke()
    }
}
