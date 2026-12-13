package com.universalmedialibrary.ui.settings

import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.ui.media.navigation.MediaRoutes
import org.junit.Test

class HelpFaqCatalogTest {

    @Test
    fun `blank query returns full catalog`() {
        assertThat(HelpFaqCatalog.filter("")).hasSize(HelpFaqCatalog.items.size)
        assertThat(HelpFaqCatalog.filter("   ")).hasSize(HelpFaqCatalog.items.size)
    }

    @Test
    fun `keyword search filters matching FAQ items`() {
        val podcastResults = HelpFaqCatalog.filter("podcast sync")
        assertThat(podcastResults).isNotEmpty()
        assertThat(podcastResults.first().id).isEqualTo("podcast_sync")

        val storageResults = HelpFaqCatalog.filter("storage permission")
        assertThat(storageResults).isNotEmpty()
        assertThat(storageResults.first().settingsRoute).isEqualTo(MediaRoutes.SETTINGS_STORAGE)

        val playbackResults = HelpFaqCatalog.filter("stutter")
        assertThat(playbackResults).isNotEmpty()
        assertThat(playbackResults.first().settingsRoute).isEqualTo(MediaRoutes.SETTINGS_PLAYBACK)
    }

    @Test
    fun `unmatched query returns empty list`() {
        assertThat(HelpFaqCatalog.filter("nonexistent_xyz_topic")).isEmpty()
    }
}
