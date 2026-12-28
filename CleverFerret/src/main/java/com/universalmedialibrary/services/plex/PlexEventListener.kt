package com.universalmedialibrary.services.plex

import android.content.Context
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.universalmedialibrary.data.local.dao.PlexServerDao
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.jobs.WorkScheduler
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Typed real-time push events emitted by a Plex Media Server via WebSocket notifications
 * or Plex Webhook payloads.
 */
sealed class PlexNotificationEvent {
    abstract val serverId: Long
    abstract val timestampMs: Long

    data class PlaybackStateChanged(
        override val serverId: Long,
        val ratingKey: String,
        val state: String,
        val viewOffset: Long?,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PlexNotificationEvent()

    data class TimelineUpdated(
        override val serverId: Long,
        val ratingKey: String,
        val sectionId: String?,
        val state: Int,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PlexNotificationEvent()

    data class RatingUpdated(
        override val serverId: Long,
        val ratingKey: String,
        val userRating: Float?,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PlexNotificationEvent()

    data class LibraryUpdated(
        override val serverId: Long,
        val sectionId: String?,
        override val timestampMs: Long = System.currentTimeMillis()
    ) : PlexNotificationEvent()
}

/**
 * Callback hook for observers interested in real-time Plex server push events.
 */
fun interface PlexEventHook {
    fun onPlexEvent(event: PlexNotificationEvent)
}

/**
 * Parses Plex WebSocket `NotificationContainer` JSON messages and Plex Webhook payloads
 * into typed [PlexNotificationEvent] instances.
 */
object PlexNotificationParser {

    private const val TIMELINE_STATE_FINISHED = 5

    fun parsePayload(
        serverId: Long,
        rawJson: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<PlexNotificationEvent> {
        if (rawJson.isBlank()) return emptyList()
        val root = runCatching { JsonParser.parseString(rawJson) }.getOrNull()
        if (root == null || !root.isJsonObject) return emptyList()
        val rootObj = root.asJsonObject

        return when {
            rootObj.has("NotificationContainer") -> parseNotificationContainer(
                serverId = serverId,
                container = rootObj.getAsJsonObject("NotificationContainer"),
                nowMs = nowMs
            )
            rootObj.has("event") -> parseWebhookPayload(
                serverId = serverId,
                rootObj = rootObj,
                nowMs = nowMs
            )
            else -> emptyList()
        }
    }

    private fun parseNotificationContainer(
        serverId: Long,
        container: JsonObject,
        nowMs: Long
    ): List<PlexNotificationEvent> {
        val type = container.getStringOrNull("type")?.lowercase() ?: return emptyList()
        return when (type) {
            "playing" -> parsePlaySessionNotifications(serverId, container, nowMs)
            "timeline" -> parseTimelineEntries(serverId, container, nowMs)
            else -> emptyList()
        }
    }

    private fun parsePlaySessionNotifications(
        serverId: Long,
        container: JsonObject,
        nowMs: Long
    ): List<PlexNotificationEvent> {
        val array = container.getAsJsonArray("PlaySessionStateNotification") ?: return emptyList()
        return array.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val obj = element.asJsonObject
            val ratingKey = obj.getStringOrNull("ratingKey")
                ?: extractRatingKeyFromPath(obj.getStringOrNull("key"))
                ?: return@mapNotNull null
            val state = obj.getStringOrNull("state") ?: "playing"
            val viewOffset = obj.getLongOrNull("viewOffset")
            PlexNotificationEvent.PlaybackStateChanged(
                serverId = serverId,
                ratingKey = ratingKey,
                state = state,
                viewOffset = viewOffset,
                timestampMs = nowMs
            )
        }
    }

    private fun parseTimelineEntries(
        serverId: Long,
        container: JsonObject,
        nowMs: Long
    ): List<PlexNotificationEvent> {
        val array = container.getAsJsonArray("TimelineEntry") ?: return emptyList()
        return array.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val obj = element.asJsonObject
            val itemId = obj.getStringOrNull("itemID") ?: return@mapNotNull null
            val state = obj.getIntOrNull("state") ?: TIMELINE_STATE_FINISHED
            val sectionId = obj.getStringOrNull("sectionID")
            val updatedAt = PlexProgressReconciler.normalizePlexTimestampMillis(
                obj.getLongOrNull("updatedAt")
            ) ?: nowMs
            PlexNotificationEvent.TimelineUpdated(
                serverId = serverId,
                ratingKey = itemId,
                sectionId = sectionId,
                state = state,
                timestampMs = updatedAt
            )
        }
    }

    private fun parseWebhookPayload(
        serverId: Long,
        rootObj: JsonObject,
        nowMs: Long
    ): List<PlexNotificationEvent> {
        val eventName = rootObj.getStringOrNull("event")?.lowercase() ?: return emptyList()
        val metadata = rootObj.get("Metadata")?.takeIf { it.isJsonObject }?.asJsonObject
        val ratingKey = metadata?.getStringOrNull("ratingKey")
        val sectionId = metadata?.getStringOrNull("librarySectionID")
        val viewOffset = metadata?.getLongOrNull("viewOffset")
        val userRating = metadata?.getFloatOrNull("userRating")

        val event = when (eventName) {
            "media.play", "media.resume" -> ratingKey?.let {
                PlexNotificationEvent.PlaybackStateChanged(serverId, it, "playing", viewOffset, nowMs)
            }
            "media.pause" -> ratingKey?.let {
                PlexNotificationEvent.PlaybackStateChanged(serverId, it, "paused", viewOffset, nowMs)
            }
            "media.stop" -> ratingKey?.let {
                PlexNotificationEvent.PlaybackStateChanged(serverId, it, "stopped", viewOffset, nowMs)
            }
            "media.scrobble" -> ratingKey?.let {
                PlexNotificationEvent.PlaybackStateChanged(serverId, it, "scrobble", viewOffset, nowMs)
            }
            "media.rate" -> ratingKey?.let {
                PlexNotificationEvent.RatingUpdated(serverId, it, userRating, nowMs)
            }
            "library.new" -> PlexNotificationEvent.LibraryUpdated(serverId, sectionId, nowMs)
            else -> null
        }
        return listOfNotNull(event)
    }

    private fun extractRatingKeyFromPath(path: String?): String? {
        if (path.isNullOrBlank()) return null
        return path.trimEnd('/').substringAfterLast('/').takeIf { it.isNotBlank() }
    }

    private fun JsonObject.getStringOrNull(key: String): String? {
        val element: JsonElement = get(key) ?: return null
        return if (element.isJsonPrimitive) element.asString else null
    }

    private fun JsonObject.getLongOrNull(key: String): Long? {
        val element: JsonElement = get(key) ?: return null
        return runCatching { if (element.isJsonPrimitive) element.asLong else null }.getOrNull()
    }

    private fun JsonObject.getIntOrNull(key: String): Int? {
        val element: JsonElement = get(key) ?: return null
        return runCatching { if (element.isJsonPrimitive) element.asInt else null }.getOrNull()
    }

    private fun JsonObject.getFloatOrNull(key: String): Float? {
        val element: JsonElement = get(key) ?: return null
        return runCatching { if (element.isJsonPrimitive) element.asFloat else null }.getOrNull()
    }
}

/**
 * Real-time Plex server event listener supporting WebSocket push notifications
 * (`/:/websockets/notifications`) and direct webhook payload ingestion.
 *
 * Immediately triggers progress and metadata reconciliation on [PlexSyncService]
 * whenever Plex reports playback, rating, or library state changes.
 */
@Singleton
class PlexEventListener internal constructor(
    private val context: Context,
    private val plexServerDao: PlexServerDao,
    private val plexSyncService: PlexSyncService,
    private val okHttpClient: OkHttpClient,
    dispatcher: CoroutineDispatcher
) : DefaultLifecycleObserver {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        plexServerDao: PlexServerDao,
        plexSyncService: PlexSyncService
    ) : this(
        context = context,
        plexServerDao = plexServerDao,
        plexSyncService = plexSyncService,
        okHttpClient = OkHttpClient.Builder()
            .pingInterval(PING_INTERVAL_SECONDS, TimeUnit.SECONDS)
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(0L, TimeUnit.MILLISECONDS)
            .build(),
        dispatcher = Dispatchers.IO
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val activeSockets = ConcurrentHashMap<Long, WebSocket>()
    private val hooks = CopyOnWriteArraySet<PlexEventHook>()

    private val _events = MutableSharedFlow<PlexNotificationEvent>(extraBufferCapacity = EVENT_BUFFER_CAPACITY)
    val events: SharedFlow<PlexNotificationEvent> = _events.asSharedFlow()

    fun registerListener(hook: PlexEventHook) {
        hooks.add(hook)
    }

    fun unregisterListener(hook: PlexEventHook) {
        hooks.remove(hook)
    }

    override fun onStart(owner: LifecycleOwner) {
        scope.launch {
            runCatching { connectAllActiveServers() }
                .onFailure { Log.w(TAG, "Failed to connect Plex event listeners on foreground: ${it.message}") }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        disconnectAll()
    }

    /**
     * Opens WebSocket notification listeners for all active Plex servers.
     */
    suspend fun connectAllActiveServers() {
        val servers = plexServerDao.getActiveServers().first()
        for (server in servers) {
            connectServer(server)
        }
    }

    /**
     * Connects to a Plex server's real-time WebSocket notification endpoint.
     */
    fun connectServer(server: PlexServer) {
        disconnectServer(server.serverId)
        val wsUrl = buildWebSocketUrl(server)
        val request = Request.Builder()
            .url(wsUrl)
            .header("X-Plex-Token", server.token)
            .header("Accept", "application/json")
            .build()

        val socket = okHttpClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    Log.i(TAG, "Connected to Plex realtime notifications for server ${server.name}")
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    scope.launch {
                        onRawNotification(server.serverId, text)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.w(TAG, "Plex realtime socket failed for ${server.name}: ${t.message}")
                    activeSockets.remove(server.serverId, webSocket)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    activeSockets.remove(server.serverId, webSocket)
                }
            }
        )
        activeSockets[server.serverId] = socket
    }

    fun disconnectServer(serverId: Long) {
        activeSockets.remove(serverId)?.close(NORMAL_CLOSURE_CODE, "Client disconnect")
    }

    fun disconnectAll() {
        val serverIds = activeSockets.keys.toList()
        for (serverId in serverIds) {
            disconnectServer(serverId)
        }
    }

    fun isConnected(serverId: Long): Boolean = activeSockets.containsKey(serverId)

    /**
     * Parses a raw Plex WebSocket or Webhook JSON payload, notifies registered hooks,
     * and triggers immediate bidirectional sync updates.
     */
    suspend fun onRawNotification(serverId: Long, rawPayload: String): List<PlexNotificationEvent> {
        val parsedEvents = PlexNotificationParser.parsePayload(serverId, rawPayload)
        for (event in parsedEvents) {
            processEvent(event)
        }
        return parsedEvents
    }

    /**
     * Processes a single typed [PlexNotificationEvent], emitting it to observers and
     * immediately updating local playback/metadata state.
     */
    suspend fun processEvent(event: PlexNotificationEvent) {
        _events.tryEmit(event)
        for (hook in hooks) {
            runCatching { hook.onPlexEvent(event) }
                .onFailure { Log.w(TAG, "PlexEventHook threw an exception: ${it.message}") }
        }

        when (event) {
            is PlexNotificationEvent.PlaybackStateChanged -> {
                plexSyncService.handleRealtimePlaybackEvent(
                    serverId = event.serverId,
                    ratingKey = event.ratingKey,
                    viewOffset = event.viewOffset,
                    state = event.state,
                    eventTimestampMs = event.timestampMs
                )
            }
            is PlexNotificationEvent.TimelineUpdated -> {
                plexSyncService.syncItemByRatingKey(
                    serverId = event.serverId,
                    ratingKey = event.ratingKey
                )
            }
            is PlexNotificationEvent.RatingUpdated -> {
                plexSyncService.syncItemByRatingKey(
                    serverId = event.serverId,
                    ratingKey = event.ratingKey
                )
            }
            is PlexNotificationEvent.LibraryUpdated -> {
                WorkScheduler.scheduleOneOffPlexSync(
                    context = context,
                    serverId = event.serverId
                )
            }
        }
    }

    internal fun buildWebSocketUrl(server: PlexServer): String {
        val wsScheme = if (server.useHttps || server.port == HTTPS_PORT) "wss" else "ws"
        val baseUrl = server.url.trimEnd('/')
        val authorityAndPath = baseUrl.substringAfter("://")
        return "$wsScheme://$authorityAndPath/:/websockets/notifications"
    }

    companion object {
        private const val TAG = "PlexEventListener"
        private const val PING_INTERVAL_SECONDS = 30L
        private const val CONNECT_TIMEOUT_SECONDS = 10L
        private const val EVENT_BUFFER_CAPACITY = 64
        private const val NORMAL_CLOSURE_CODE = 1000
        private const val HTTPS_PORT = 443
    }
}
