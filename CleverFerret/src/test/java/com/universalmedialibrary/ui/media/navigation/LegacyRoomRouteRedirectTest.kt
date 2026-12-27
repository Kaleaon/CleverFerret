package com.universalmedialibrary.ui.media.navigation

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.universalmedialibrary.ui.media.navigation.graphs.legacyContentRoutes
import com.universalmedialibrary.ui.media.navigation.graphs.legacyRoutes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class LegacyRoomRouteRedirectTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun audioPlayerRoute_preservesLegacyPathAndEncodesOptionalMediaId() {
        assertEquals("player/audio/music", MediaRoutes.audioPlayerRoute("music"))
        assertEquals("player/audio/audiobook", MediaRoutes.audioPlayerRoute("audiobook", "   "))
        assertEquals("player/audio/audiobook?mediaId=42", MediaRoutes.audioPlayerRoute("audiobook", "42"))
    }

    @Test
    fun legacyOpdsAndDetailRoutes_redirectToCanonicalRoutes() {
        lateinit var navController: NavHostController

        composeTestRule.setContent {
            navController = rememberNavController()
            NavHost(navController = navController, startDestination = "home_stub") {
                composable("home_stub") { Text("Home Stub") }
                composable(MediaRoutes.OPDS_BROWSER) { Text("Canonical OPDS") }
                composable(
                    route = MediaRoutes.PODCAST_DETAIL,
                    arguments = listOf(navArgument("podcastId") { type = NavType.StringType })
                ) { entry ->
                    Text("PodcastDetail:${entry.arguments?.getString("podcastId")}")
                }
                composable(
                    route = MediaRoutes.MEDIA_DETAIL,
                    arguments = listOf(
                        navArgument("mediaType") { type = NavType.StringType },
                        navArgument("mediaId") { type = NavType.StringType }
                    )
                ) { entry ->
                    val type = entry.arguments?.getString("mediaType")
                    val id = entry.arguments?.getString("mediaId")
                    Text("MediaDetail:$type:$id")
                }
                legacyContentRoutes(navController = navController, onShowSnackbar = {})
                legacyRoutes(navController = navController, onShowSnackbar = {})
            }
        }

        assertRedirect(navController, "opds_catalog", "Canonical OPDS", MediaRoutes.OPDS_BROWSER)
        assertRedirect(navController, "detail/42", "MediaDetail:unknown:42", MediaRoutes.MEDIA_DETAIL)
        assertRedirect(navController, "podcast_detail/99", "PodcastDetail:99", MediaRoutes.PODCAST_DETAIL)
        assertRedirect(navController, "book_details/15", "MediaDetail:book:15", MediaRoutes.MEDIA_DETAIL)
        assertRedirect(navController, "album/27", "MediaDetail:album:27", MediaRoutes.MEDIA_DETAIL)
        assertRedirect(navController, "artist/31", "MediaDetail:artist:31", MediaRoutes.MEDIA_DETAIL)
    }

    private fun assertRedirect(
        navController: NavHostController,
        legacyRoute: String,
        expectedText: String,
        expectedDestinationRoute: String
    ) {
        composeTestRule.runOnUiThread {
            navController.navigate(legacyRoute)
        }
        composeTestRule.waitForIdle()

        assertEquals(expectedDestinationRoute, navController.currentDestination?.route)
        composeTestRule.onNodeWithText(expectedText).assertIsDisplayed()

        composeTestRule.runOnUiThread {
            navController.popBackStack()
        }
        composeTestRule.waitForIdle()
        assertEquals("home_stub", navController.currentDestination?.route)
    }
}
