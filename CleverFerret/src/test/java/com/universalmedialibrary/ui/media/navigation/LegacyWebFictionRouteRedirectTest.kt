package com.universalmedialibrary.ui.media.navigation

import android.net.Uri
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class LegacyWebFictionRouteRedirectTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun legacyWebFictionRoute_redirectsToCanonicalReader_andPopsLegacyFromBackstack() {
        lateinit var navController: NavHostController
        var receivedMediaType: String? = null
        var receivedMediaId: String? = null

        composeTestRule.setContent {
            navController = rememberNavController()
            NavHost(
                navController = navController,
                startDestination = "catalog"
            ) {
                composable("catalog") {
                    Text("Catalog Screen")
                }
                composable(
                    route = "${MediaRoutes.READER}?chapter={chapter}",
                    arguments = listOf(
                        navArgument("mediaType") { type = NavType.StringType },
                        navArgument("mediaId") { type = NavType.StringType },
                        navArgument("chapter") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        }
                    )
                ) { backStackEntry ->
                    receivedMediaType = backStackEntry.arguments?.getString("mediaType")
                    receivedMediaId = backStackEntry.arguments?.getString("mediaId")
                    Text("Reader:$receivedMediaType:$receivedMediaId")
                }
                legacyContentRoutes(
                    navController = navController,
                    onShowSnackbar = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Catalog Screen").assertIsDisplayed()

        composeTestRule.runOnUiThread {
            navController.navigate("webfiction_story/42")
        }
        composeTestRule.waitForIdle()

        assertEquals("webfiction", receivedMediaType)
        assertEquals("42", receivedMediaId)
        assertEquals(
            "${MediaRoutes.READER}?chapter={chapter}",
            navController.currentDestination?.route
        )
        assertEquals("catalog", navController.previousBackStackEntry?.destination?.route)
        composeTestRule.onNodeWithText("Reader:webfiction:42").assertIsDisplayed()

        // Navigating back should return cleanly to catalog without re-triggering the redirect.
        composeTestRule.runOnUiThread {
            navController.popBackStack()
        }
        composeTestRule.waitForIdle()

        assertEquals("catalog", navController.currentDestination?.route)
        assertNull(navController.previousBackStackEntry)
        composeTestRule.onNodeWithText("Catalog Screen").assertIsDisplayed()
    }

    @Test
    fun legacyWebFictionRoute_preservesEncodedSpecialCharactersInStoryId() {
        lateinit var navController: NavHostController
        var receivedMediaType: String? = null
        var receivedMediaId: String? = null
        val rawStoryId = "royalroad/story-99?part=1"

        composeTestRule.setContent {
            navController = rememberNavController()
            NavHost(
                navController = navController,
                startDestination = "catalog"
            ) {
                composable("catalog") {
                    Text("Catalog Screen")
                }
                composable(
                    route = "${MediaRoutes.READER}?chapter={chapter}",
                    arguments = listOf(
                        navArgument("mediaType") { type = NavType.StringType },
                        navArgument("mediaId") { type = NavType.StringType },
                        navArgument("chapter") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        }
                    )
                ) { backStackEntry ->
                    receivedMediaType = backStackEntry.arguments?.getString("mediaType")
                    receivedMediaId = backStackEntry.arguments?.getString("mediaId")
                    Text("Reader:$receivedMediaType:$receivedMediaId")
                }
                legacyContentRoutes(
                    navController = navController,
                    onShowSnackbar = {}
                )
            }
        }

        composeTestRule.runOnUiThread {
            navController.navigate("webfiction_story/${Uri.encode(rawStoryId)}")
        }
        composeTestRule.waitForIdle()

        assertEquals("webfiction", receivedMediaType)
        assertEquals(rawStoryId, receivedMediaId)
        assertEquals("catalog", navController.previousBackStackEntry?.destination?.route)
    }

    @Test
    fun legacyWebFictionRoute_blankStoryId_popsBackWithoutNavigatingToReader() {
        lateinit var navController: NavHostController
        var readerReached = false

        composeTestRule.setContent {
            navController = rememberNavController()
            NavHost(
                navController = navController,
                startDestination = "catalog"
            ) {
                composable("catalog") {
                    Text("Catalog Screen")
                }
                composable(
                    route = "${MediaRoutes.READER}?chapter={chapter}",
                    arguments = listOf(
                        navArgument("mediaType") { type = NavType.StringType },
                        navArgument("mediaId") { type = NavType.StringType },
                        navArgument("chapter") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        }
                    )
                ) {
                    readerReached = true
                    Text("Reader")
                }
                legacyContentRoutes(
                    navController = navController,
                    onShowSnackbar = {}
                )
            }
        }

        composeTestRule.runOnUiThread {
            navController.navigate("webfiction_story/%20")
        }
        composeTestRule.waitForIdle()

        assertEquals(false, readerReached)
        assertEquals("catalog", navController.currentDestination?.route)
        composeTestRule.onNodeWithText("Catalog Screen").assertIsDisplayed()
    }
}
