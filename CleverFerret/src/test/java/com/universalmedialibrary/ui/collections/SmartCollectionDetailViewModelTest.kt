package com.universalmedialibrary.ui.collections

import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.entity.CollectionQuery
import com.universalmedialibrary.data.local.entity.CollectionQueryRule
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.QueryOperator
import com.universalmedialibrary.data.local.entity.SmartCollectionRule
import com.universalmedialibrary.data.local.entity.SmartCollectionType
import com.universalmedialibrary.services.collections.SmartCollectionEngine
import io.mockk.coEvery
import io.mockk.coVerify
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
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SmartCollectionDetailViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val json = Json { encodeDefaults = true }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadsRuleSummaryAndCachedItemsAndSupportsManualRefresh() = runTest {
        val engine = mockk<SmartCollectionEngine>()
        val rule = SmartCollectionRule(
            ruleId = 7L,
            name = "Dune Series",
            collectionType = SmartCollectionType.BOOK_SERIES,
            description = "Found 2 Dune books",
            queryRules = json.encodeToString(
                CollectionQuery(
                    rules = listOf(CollectionQueryRule("title", QueryOperator.CONTAINS, "Dune"))
                )
            ),
            targetMediaTypes = json.encodeToString(listOf("BOOK")),
            lastRefreshed = System.currentTimeMillis()
        )
        val cachedItems = listOf(
            MediaItem(itemId = 1L, fileName = "Dune.epub", mediaType = "BOOK"),
            MediaItem(itemId = 2L, fileName = "Dune Messiah.epub", mediaType = "BOOK")
        )

        every { engine.getAllSmartCollections() } returns flowOf(listOf(rule))
        every { engine.getSmartCollectionItems(7L) } returns flowOf(cachedItems)
        coEvery { engine.refreshCollection(7L) } returns Unit

        val viewModel = SmartCollectionDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("ruleId" to 7L)),
            smartCollectionEngine = engine
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.isLoading).isFalse()
        assertThat(state.rule?.name).isEqualTo("Dune Series")
        assertThat(state.ruleSummary).contains("title contains \"Dune\"")
        assertThat(state.targetMediaTypes).containsExactly("BOOK")
        assertThat(state.items).hasSize(2)

        viewModel.refresh()
        advanceUntilIdle()

        coVerify(exactly = 1) { engine.refreshCollection(7L) }
    }
}
