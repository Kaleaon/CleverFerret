package com.universalmedialibrary.ui.accessibility

import android.app.Application
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.cleverferret.core.designsystem.EllipsizedText
import com.cleverferret.core.designsystem.minScalableHeight
import com.universalmedialibrary.ui.components.MediaControlsBar
import com.universalmedialibrary.ui.filepicker.BreadcrumbNavigation
import com.universalmedialibrary.ui.media.screens.BookChapter
import com.universalmedialibrary.ui.media.screens.BookReaderState
import com.universalmedialibrary.ui.media.screens.ReaderControlsOverlay
import com.universalmedialibrary.ui.music.Track
import com.universalmedialibrary.ui.music.TrackListItem
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Robolectric Compose UI tests verifying WCAG 2.2 SC 1.4.4 (Resize Text) and Common Failure F69
 * at 200% system font scale (`fontScale = 2.0f`) across shared components.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ComposeTextResizingTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val scaledDensity = Density(density = 1f, fontScale = 2.0f)

    @Test
    fun ellipsizedText_rendersNonZeroTextBoundsAt200PercentFontScale() {
        val longTitle = "The Incredibly Long Title of a Classic Science Fiction Novel"
        var hasVisualOverflow = false

        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides scaledDensity) {
                MaterialTheme {
                    Box(modifier = Modifier.width(120.dp)) {
                        EllipsizedText(
                            text = longTitle,
                            maxLines = 1,
                            onTextLayout = { result -> hasVisualOverflow = result.hasVisualOverflow }
                        )
                    }
                }
            }
        }

        val node = composeTestRule.onNodeWithText(longTitle)
        node.assertIsDisplayed()
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue("EllipsizedText height should be > 0 at 200% scale", bounds.height > 0.dp)
        assertTrue("EllipsizedText should report ellipsis overflow when constrained", hasVisualOverflow)
    }

    @Test
    fun minScalableHeight_expandsContainerBeyondMinimumAt200PercentFontScale() {
        var containerHeightPx = 0
        val title = "The Incredibly Long Title of a Classic Science Fiction Novel"
        val subtitle = "Chapter 12 · 3h 20m remaining"

        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides scaledDensity) {
                MaterialTheme {
                    Column(
                        modifier = Modifier
                            .width(360.dp)
                            .minScalableHeight(48.dp)
                            .onSizeChanged { containerHeightPx = it.height }
                    ) {
                        EllipsizedText(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1
                        )
                        EllipsizedText(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        composeTestRule.waitForIdle()
        val titleBounds = composeTestRule.onNodeWithText(title)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val subtitleBounds = composeTestRule.onNodeWithText(subtitle)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue("Title height should be > 0", titleBounds.height > 0.dp)
        assertTrue("Subtitle height should be > 0", subtitleBounds.height > 0.dp)
        assertTrue(
            "Container ($containerHeightPx px) should expand beyond 48.dp baseline at 200% font scale",
            containerHeightPx > 48
        )
        assertTrue(
            "Container ($containerHeightPx px) should enclose scaled subtitle (${subtitleBounds.bottom})",
            containerHeightPx.dp >= subtitleBounds.bottom
        )
    }

    @Test
    fun mediaControlsBar_expandsBeyondBaselineHeightAt200PercentFontScale() {
        var containerHeightPx = 0
        val title = "Symphony No. 9 in D Minor, Op. 125 (Choral)"
        val artist = "Ludwig van Beethoven & Philharmonic Orchestra"

        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides scaledDensity) {
                MaterialTheme {
                    Box(
                        modifier = Modifier
                            .width(360.dp)
                            .onSizeChanged { containerHeightPx = it.height }
                    ) {
                        MediaControlsBar(
                            isVisible = true,
                            title = title,
                            artist = artist,
                            isPlaying = true,
                            onPlayPause = {},
                            onSkipNext = {},
                            onSkipPrevious = {},
                            onClick = {}
                        )
                    }
                }
            }
        }

        composeTestRule.waitForIdle()
        val titleBounds = composeTestRule.onNodeWithText(title)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val artistBounds = composeTestRule.onNodeWithText(artist)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "MediaControlsBar should expand beyond 72.dp baseline at fontScale=2.0f (actual: $containerHeightPx px)",
            containerHeightPx > 72
        )
        assertTrue("MediaControlsBar title height should be > 0", titleBounds.height > 0.dp)
        assertTrue("MediaControlsBar artist height should be > 0", artistBounds.height > 0.dp)
        assertTrue(
            "MediaControlsBar container ($containerHeightPx px) must enclose scaled artist (${artistBounds.bottom})",
            containerHeightPx.dp >= artistBounds.bottom
        )
    }

    @Test
    fun trackListItem_rendersAllMetadataLinesWithoutClippingAt200PercentFontScale() {
        var containerHeightPx = 0
        val track = Track(
            id = 1L,
            title = "A Very Long Track Title That Should Ellipsize Cleanly",
            artist = "The Symphony Orchestra Ensemble",
            album = "Complete Recorded Works Deluxe Edition",
            albumId = null,
            albumArtist = "The Symphony Orchestra Ensemble",
            genre = "Classical",
            year = 2024,
            duration = 245_000L,
            trackNumber = 3,
            discNumber = 1,
            bitrate = 320,
            dateAdded = 0L,
            dateModified = 0L,
            uri = Uri.parse("content://media/external/audio/media/1"),
            path = null,
            mimeType = "audio/mpeg"
        )

        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides scaledDensity) {
                MaterialTheme {
                    Box(
                        modifier = Modifier
                            .width(360.dp)
                            .onSizeChanged { containerHeightPx = it.height }
                    ) {
                        TrackListItem(track = track, compact = false, onClick = {})
                    }
                }
            }
        }

        composeTestRule.waitForIdle()
        val titleBounds = composeTestRule.onNodeWithText(track.title!!)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val artistBounds = composeTestRule.onNodeWithText(track.displayArtist)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue("TrackListItem title height should be > 0", titleBounds.height > 0.dp)
        assertTrue("TrackListItem artist height should be > 0", artistBounds.height > 0.dp)
        assertTrue(
            "TrackListItem container ($containerHeightPx px) should enclose scaled text",
            containerHeightPx.dp >= artistBounds.bottom
        )
    }

    @Test
    fun readerControlsOverlay_rendersScaledHeaderTextWithoutClipping() {
        val state = BookReaderState(
            bookId = "book-1",
            bookTitle = "The Hitchhiker's Guide to the Galaxy Omnibus Edition",
            currentChapter = BookChapter(
                id = "ch-1",
                title = "Chapter 1: Far Out in the Uncharted Backwaters",
                startPage = 1
            ),
            currentPage = 10,
            totalPages = 240
        )

        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides scaledDensity) {
                MaterialTheme {
                    Box(modifier = Modifier.width(360.dp)) {
                        ReaderControlsOverlay(
                            state = state,
                            onClose = {},
                            onShowSettings = {},
                            onShowTOC = {},
                            onShowSearch = {},
                            onShowBookmarks = {},
                            onBookmarkToggle = {},
                            onTTSToggle = {},
                            onPageSelect = {}
                        )
                    }
                }
            }
        }

        composeTestRule.waitForIdle()
        val bookBounds = composeTestRule.onNodeWithText(state.bookTitle)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val chapterBounds = composeTestRule.onNodeWithText(state.currentChapter!!.title)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue("ReaderControlsOverlay book title height should be > 0", bookBounds.height > 0.dp)
        assertTrue("ReaderControlsOverlay chapter title height should be > 0", chapterBounds.height > 0.dp)
        assertTrue(
            "Chapter text should sit below book title without overlap",
            chapterBounds.top >= bookBounds.bottom - 1.dp
        )
    }

    @Test
    fun breadcrumbNavigation_expandsBeyondBaseline32DpAt200PercentFontScale() {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides scaledDensity) {
                MaterialTheme {
                    Box(modifier = Modifier.width(360.dp)) {
                        BreadcrumbNavigation(
                            currentPath = "/storage/Audiobooks",
                            onPathClick = {},
                            onQuickAccessClick = {}
                        )
                    }
                }
            }
        }

        composeTestRule.waitForIdle()
        val segmentNode = composeTestRule.onNodeWithText("Audiobooks")
            .assertIsDisplayed()
        val segmentBounds = segmentNode.getUnclippedBoundsInRoot()

        assertTrue(
            "Breadcrumb segment button/text should expand beyond 32.dp baseline at fontScale=2.0f (actual: ${segmentBounds.height})",
            segmentBounds.height > 32.dp
        )
    }
}
