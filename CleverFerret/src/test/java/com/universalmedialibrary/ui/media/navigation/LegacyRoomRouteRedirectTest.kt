package com.universalmedialibrary.ui.media.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Ported from LegacyRoomRouteRedirectTest when the legacy route graphs were
 * removed: the legacy redirect cases went with the graphs, the canonical
 * MediaRoutes.audioPlayerRoute contract remains.
 */
class LegacyRoomRouteRedirectTest {

    @Test
    fun audioPlayerRoute_preservesLegacyPathAndEncodesOptionalMediaId() {
        assertEquals("player/audio/music", MediaRoutes.audioPlayerRoute("music"))
        assertEquals("player/audio/audiobook", MediaRoutes.audioPlayerRoute("audiobook", "   "))
        assertEquals("player/audio/audiobook?mediaId=42", MediaRoutes.audioPlayerRoute("audiobook", "42"))
    }
}
