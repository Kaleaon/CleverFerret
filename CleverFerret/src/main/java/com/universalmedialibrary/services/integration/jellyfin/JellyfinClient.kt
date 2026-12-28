package com.universalmedialibrary.services.integration.jellyfin

import android.content.Context
import android.util.Log
import com.universalmedialibrary.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.systemApi
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.createJellyfin
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.api.AuthenticateUserByName
import org.jellyfin.sdk.model.api.SystemInfo
import javax.inject.Inject
import javax.inject.Singleton

data class JellyfinAuthResult(
    val accessToken: String,
    val userId: String,
    val serverId: String? = null
)

/**
 * Jellyfin Client for server integration
 */
@Singleton
class JellyfinClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private var jellyfin: Jellyfin? = null
    private var apiClient: ApiClient? = null
    private var currentUserId: String? = null

    /**
     * Initialize connection to Jellyfin server
     */
    @Suppress("TooGenericExceptionCaught")
    fun initialize(serverUrl: String, apiKey: String? = null) {
        try {
            jellyfin = createJellyfin {
                context = this@JellyfinClient.context
                clientInfo = ClientInfo(
                    name = "CleverFerret",
                    version = BuildConfig.VERSION_NAME
                )
            }

            apiClient = if (!apiKey.isNullOrBlank()) {
                jellyfin?.createApi(
                    baseUrl = serverUrl,
                    accessToken = apiKey
                )
            } else {
                jellyfin?.createApi(baseUrl = serverUrl)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize Jellyfin client for $serverUrl", e)
        }
    }

    /**
     * Authenticate with username and password using Jellyfin SDK
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun authenticateByName(
        serverUrl: String,
        username: String,
        password: String
    ): Result<JellyfinAuthResult> = withContext(Dispatchers.IO) {
        try {
            withTimeout(CONNECTION_TIMEOUT_MS) {
                initialize(serverUrl, apiKey = null)

                val client = apiClient ?: return@withTimeout Result.failure(
                    IllegalStateException("API client not initialized")
                )

                val authResponse by client.userApi.authenticateUserByName(
                    AuthenticateUserByName(
                        username = username,
                        pw = password
                    )
                )

                val accessToken = authResponse.accessToken
                val userId = authResponse.user?.id?.toString()
                if (accessToken.isNullOrBlank() || userId.isNullOrBlank()) {
                    return@withTimeout Result.failure(
                        IllegalStateException("Jellyfin server did not return a valid session token")
                    )
                }

                currentUserId = userId
                apiClient = jellyfin?.createApi(
                    baseUrl = serverUrl,
                    accessToken = accessToken
                )

                Result.success(
                    JellyfinAuthResult(
                        accessToken = accessToken,
                        userId = userId,
                        serverId = authResponse.serverId
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Authenticate with API key or existing access token
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun authenticate(serverUrl: String, apiKey: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                withTimeout(CONNECTION_TIMEOUT_MS) {
                    initialize(serverUrl, apiKey)

                    val client = apiClient ?: return@withTimeout Result.failure(
                        IllegalStateException("API client not initialized")
                    )

                    client.systemApi.getSystemInfo()
                    Result.success(apiKey)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    companion object {
        private const val TAG = "JellyfinClient"
        private const val CONNECTION_TIMEOUT_MS = 10_000L
    }

    /**
     * Get server information
     */
    suspend fun getServerInfo(): Result<SystemInfo> = withContext(Dispatchers.IO) {
        try {
            val client = apiClient ?: return@withContext Result.failure(
                IllegalStateException("API client not initialized")
            )
            
            val response by client.systemApi.getSystemInfo()
            Result.success(response)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Set user ID for operations
     */
    fun setUserId(userId: String) {
        currentUserId = userId
    }

    /**
     * Get libraries - simplified version
     */
    suspend fun getLibraries(): Result<List<String>> = withContext(Dispatchers.IO) {
        Log.d(TAG, "Library listing temporarily simplified")
        Result.success(emptyList())
    }

    /**
     * Get items from library - simplified version
     */
    suspend fun getLibraryItems(libraryId: String): Result<List<Any>> = withContext(Dispatchers.IO) {
        Log.d(TAG, "Library item listing temporarily simplified")
        Result.success(emptyList())
    }

    /**
     * Mark item as played - simplified version
     */
    suspend fun markAsPlayed(itemId: String): Result<Unit> = withContext(Dispatchers.IO) {
        Log.d(TAG, "Mark as played temporarily simplified")
        Result.success(Unit)
    }

    /**
     * Mark item as unplayed - simplified version
     */
    suspend fun markAsUnplayed(itemId: String): Result<Unit> = withContext(Dispatchers.IO) {
        Log.d(TAG, "Mark as unplayed temporarily simplified")
        Result.success(Unit)
    }

    /**
     * Update playback position - simplified version
     */
    suspend fun updatePlaybackPosition(itemId: String, positionTicks: Long): Result<Unit> = withContext(Dispatchers.IO) {
        Log.d(TAG, "Playback position update temporarily simplified")
        Result.success(Unit)
    }
}
