package com.universalmedialibrary.services.plex

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.universalmedialibrary.data.local.dao.PlexServerDao
import com.universalmedialibrary.data.local.entity.PlexServer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlexEventListenerTest {

    private val context = mockk<Context>(relaxed = true)
    private val plexServerDao = mockk<PlexServerDao>(relaxed = true)
    private val plexSyncService = mockk<PlexSyncService>(relaxed = true)
    private val okHttpClient = mockk<OkHttpClient>(relaxed = true)

    private lateinit var listener: PlexEventListener

    private val server = PlexServer(
        serverId = 7L,
        name = "LivingRoomPlex",
        host = "192.168.1.50",
        port = 32400,
        token = "plex-token-abc",
        machineIdentifier = "machine-xyz"
    )

    @Before
    fun setUp() {
        listener = PlexEventListener(
            context = context,
            plexServerDao = plexServerDao,
            plexSyncService = plexSyncService,
            okHttpClient = okHttpClient,
            dispatcher = Dispatchers.Unconfined
        )
    }

    @Test
    fun `onRawNotification parses PlaySessionStateNotification and triggers immediate progress update`() = runBlocking {
        val payload = """
            {
              "NotificationContainer": {
                "type": "playing",
                "size": 1,
                "PlaySessionStateNotification": [
                  {
                    "sessionKey": "12",
                    "ratingKey": "456",
                    "viewOffset": 125000,
                    "state": "paused",
                    "key": "/library/metadata/456"
                  }
                ]
              }
            }
        """.trimIndent()

        coEvery {
            plexSyncService.handleRealtimePlaybackEvent(any(), any(), any(), any(), any())
        } returns Result.success(Unit)

        val hookEvents = mutableListOf<PlexNotificationEvent>()
        listener.registerListener { hookEvents.add(it) }

        val events = listener.onRawNotification(serverId = 7L, rawPayload = payload)

        assertEquals(1, events.size)
        val event = events.first() as PlexNotificationEvent.PlaybackStateChanged
        assertEquals("456", event.ratingKey)
        assertEquals("paused", event.state)
        assertEquals(125_000L, event.viewOffset)
        assertEquals(1, hookEvents.size)

        coVerify(exactly = 1) {
            plexSyncService.handleRealtimePlaybackEvent(
                serverId = 7L,
                ratingKey = "456",
                viewOffset = 125_000L,
                state = "paused",
                eventTimestampMs = any()
            )
        }
    }

    @Test
    fun `onRawNotification parses TimelineEntry and triggers targeted item sync`() = runBlocking {
        val payload = """
            {
              "NotificationContainer": {
                "type": "timeline",
                "size": 1,
                "TimelineEntry": [
                  {
                    "itemID": 789,
                    "sectionID": 2,
                    "state": 5,
                    "updatedAt": 1700000000
                  }
                ]
              }
            }
        """.trimIndent()

        coEvery { plexSyncService.syncItemByRatingKey(7L, "789") } returns Result.success(Unit)

        val events = listener.onRawNotification(serverId = 7L, rawPayload = payload)

        assertEquals(1, events.size)
        val event = events.first() as PlexNotificationEvent.TimelineUpdated
        assertEquals("789", event.ratingKey)
        assertEquals("2", event.sectionId)
        assertEquals(1_700_000_000_000L, event.timestampMs)

        coVerify(exactly = 1) { plexSyncService.syncItemByRatingKey(7L, "789") }
    }

    @Test
    fun `onRawNotification parses Plex webhook media rate event and triggers item sync`() = runBlocking {
        val webhookJson = """
            {
              "event": "media.rate",
              "Metadata": {
                "ratingKey": "321",
                "userRating": 8.0
              }
            }
        """.trimIndent()

        coEvery { plexSyncService.syncItemByRatingKey(7L, "321") } returns Result.success(Unit)

        val events = listener.onRawNotification(serverId = 7L, rawPayload = webhookJson)

        assertEquals(1, events.size)
        val event = events.first() as PlexNotificationEvent.RatingUpdated
        assertEquals("321", event.ratingKey)
        assertEquals(8.0f, event.userRating)

        coVerify(exactly = 1) { plexSyncService.syncItemByRatingKey(7L, "321") }
    }

    @Test
    fun `connectServer opens WebSocket to Plex notifications endpoint and disconnectServer closes it`() {
        val mockSocket = mockk<WebSocket>(relaxed = true)
        val requestSlot = io.mockk.slot<okhttp3.Request>()
        every { okHttpClient.newWebSocket(capture(requestSlot), any()) } returns mockSocket

        listener.connectServer(server)
        assertTrue(listener.isConnected(7L))
        assertEquals(
            "wss://192.168.1.50:32400/:/websockets/notifications",
            listener.buildWebSocketUrl(server)
        )
        assertEquals("plex-token-abc", requestSlot.captured.header("X-Plex-Token"))
        assertFalse(requestSlot.captured.url.toString().contains("X-Plex-Token"))

        val httpServer = server.copy(scheme = "http")
        assertEquals(
            "ws://192.168.1.50:32400/:/websockets/notifications",
            listener.buildWebSocketUrl(httpServer)
        )

        listener.disconnectServer(7L)
        assertFalse(listener.isConnected(7L))
        verify(exactly = 1) { mockSocket.close(1000, any()) }
    }

    @Test
    fun `lifecycle observer connects active servers on foreground and closes sockets on background`() {
        val mockSocket = mockk<WebSocket>(relaxed = true)
        every { plexServerDao.getActiveServers() } returns flowOf(listOf(server))
        every { okHttpClient.newWebSocket(any(), any()) } returns mockSocket

        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.addObserver(listener)

        // App enters foreground
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        assertTrue(listener.isConnected(7L))
        verify(exactly = 1) { okHttpClient.newWebSocket(any(), any()) }

        // App moves to background
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        assertFalse(listener.isConnected(7L))
        verify(exactly = 1) { mockSocket.close(1000, any()) }
    }
}
