package com.universalmedialibrary.ui.tags

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.UnifiedTagWithUsage
import com.universalmedialibrary.data.local.entity.TagType
import com.universalmedialibrary.data.local.entity.UnifiedTag
import com.universalmedialibrary.data.repository.StoryRepository
import com.universalmedialibrary.data.repository.TagRepository
import com.universalmedialibrary.services.search.UniversalSearchEngine
import com.universalmedialibrary.ui.media.viewmodels.UniversalSearchViewModel
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class UniversalTagExplorerViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun buildSearchRouteForSelection_joinsMultipleTagsWithCommasAndRoundTripsIntoSearchViewModel() = runTest {
        val tagRepository = mockk<TagRepository>()
        val sciFi = UnifiedTag(tagId = 1L, name = "sci-fi", type = TagType.USER_DEFINED, usageCount = 5)
        val spaceOpera = UnifiedTag(tagId = 2L, name = "space-opera", type = TagType.USER_DEFINED, usageCount = 3)
        every { tagRepository.observeTagUsage(any()) } returns flowOf(
            listOf(
                UnifiedTagWithUsage(sciFi, filteredUsage = 5),
                UnifiedTagWithUsage(spaceOpera, filteredUsage = 3)
            )
        )
        every { tagRepository.getPopularTags(any()) } returns flowOf(listOf(sciFi, spaceOpera))
        coEvery { tagRepository.getTagsByNames(any()) } returns listOf(sciFi, spaceOpera)

        val explorerVm = UniversalTagExplorerViewModel(tagRepository)
        advanceUntilIdle()

        explorerVm.toggleTagSelection(1L)
        explorerVm.toggleTagSelection(2L)
        advanceUntilIdle()

        val route = explorerVm.buildSearchRouteForSelection()
        assertThat(route).isEqualTo("enhanced_search?tags=${Uri.encode("sci-fi,space-opera")}")

        val tagsParam = Uri.parse("app://$route").getQueryParameter("tags")
        assertThat(tagsParam).isEqualTo("sci-fi,space-opera")

        val storyRepo = mockk<StoryRepository>()
        every { storyRepo.getAllStories() } returns flowOf(emptyList())
        val searchEngine = mockk<UniversalSearchEngine>(relaxed = true)

        val searchVm = UniversalSearchViewModel(
            savedStateHandle = SavedStateHandle(mapOf("tags" to tagsParam)),
            storyRepository = storyRepo,
            tagRepository = tagRepository,
            universalSearchEngine = searchEngine
        )

        assertThat(searchVm.selectedTags.value).containsExactly("sci-fi", "space-opera")
    }
}
