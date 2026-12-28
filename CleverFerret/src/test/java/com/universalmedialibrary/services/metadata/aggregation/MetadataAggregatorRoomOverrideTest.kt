package com.universalmedialibrary.services.metadata.aggregation

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.repository.RoomUserMetadataOverrideRepository
import com.universalmedialibrary.services.metadata.MetadataSource
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MetadataAggregatorRoomOverrideTest {

    private lateinit var database: AppDatabase
    private lateinit var overrideRepository: RoomUserMetadataOverrideRepository
    private lateinit var aggregator: MetadataAggregator

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        overrideRepository = RoomUserMetadataOverrideRepository(database.userMetadataOverrideDao())
        aggregator = MetadataAggregator(overrideRepository = overrideRepository)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `locked Room overrides win over higher-scoring remote provider values on subsequent aggregate runs`() = runTest {
        val itemId = "42"
        val now = 1_700_000_000_000L

        overrideRepository.saveOverrides(
            itemId = itemId,
            overrides = listOf(
                UserMetadataOverride(
                    field = MetadataField.TITLE,
                    value = "Dune (Collector's Edition)",
                    policy = OverridePolicy.LOCKED,
                    updatedAtEpochMs = now - 10_000L
                ),
                UserMetadataOverride(
                    field = MetadataField.AUTHOR,
                    value = listOf("Frank Herbert"),
                    policy = OverridePolicy.LOCKED,
                    updatedAtEpochMs = now - 10_000L
                )
            )
        )

        val remoteCandidates = listOf(
            MetadataCandidateBundle(
                source = MetadataSource.GOOGLE_BOOKS,
                fetchedAtEpochMs = now,
                title = "Dune",
                authors = listOf("F. Herbert"),
                description = "Set on the desert planet Arrakis."
            ),
            MetadataCandidateBundle(
                source = MetadataSource.OPEN_LIBRARY,
                fetchedAtEpochMs = now,
                title = "Dune",
                authors = listOf("Frank P. Herbert"),
                description = "Paul Atreides leads nomadic tribes across Arrakis."
            )
        )

        val result = aggregator.aggregate(
            candidates = remoteCandidates,
            itemId = itemId,
            nowEpochMs = now
        )

        assertThat(result.title?.value).isEqualTo("Dune (Collector's Edition)")
        assertThat(result.title?.provenance?.source).isEqualTo(MetadataSource.USER_OVERRIDE)
        assertThat(result.author?.value).containsExactly("Frank Herbert")
        assertThat(result.author?.provenance?.source).isEqualTo(MetadataSource.USER_OVERRIDE)
        // Non-locked fields still resolve from remote providers
        assertThat(result.description?.provenance?.source).isNotEqualTo(MetadataSource.USER_OVERRIDE)
        // Remote candidates remain preserved as alternatives
        assertThat(result.alternatives[MetadataField.TITLE]).isNotEmpty()
    }
}
