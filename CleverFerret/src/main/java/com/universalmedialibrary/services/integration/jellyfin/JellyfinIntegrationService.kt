package com.universalmedialibrary.services.integration.jellyfin

import com.universalmedialibrary.data.local.dao.ExternalMediaEntityDao
import com.universalmedialibrary.data.local.entity.ExternalMediaEntity
import com.universalmedialibrary.services.integration.IntegrationProvider
import com.universalmedialibrary.services.integration.ProviderStatus
import com.universalmedialibrary.services.integration.ProviderSyncResult
import com.universalmedialibrary.services.integration.ProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class JellyfinIntegrationService @Inject constructor(
    private val externalMediaEntityDao: ExternalMediaEntityDao
) : IntegrationProvider {

    override val providerId: String = "jellyfin"
    override val providerName: String = "Jellyfin Media Server"
    override val providerType: ProviderType = ProviderType.JELLYFIN

    private val _providerStatus = MutableStateFlow(
        ProviderStatus(
            providerId = providerId,
            name = providerName,
            providerType = providerType,
            isConnected = false
        )
    )
    override val status: StateFlow<ProviderStatus> = _providerStatus.asStateFlow()

    private var serverUrl: String? = null
    private var apiKey: String? = null

    fun createApi(baseUrl: String, interceptor: okhttp3.Interceptor? = null): JellyfinApi {
        val clientBuilder = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val updatedRequest = if (request.header("X-Emby-Authorization") == null) {
                    request.newBuilder()
                        .header("X-Emby-Authorization", CLIENT_AUTH_HEADER)
                        .build()
                } else {
                    request
                }
                chain.proceed(updatedRequest)
            }
        if (interceptor != null) {
            clientBuilder.addInterceptor(interceptor)
        }
        val client = clientBuilder.build()
        return Retrofit.Builder()
            .baseUrl(if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/")
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(JellyfinApi::class.java)
    }

    companion object {
        private const val CLIENT_AUTH_HEADER =
            "MediaBrowser Client=\"CleverFerret\", Device=\"Android\", DeviceId=\"CleverFerret-Android\", Version=\"1.0\""
    }

    override suspend fun connect(config: Map<String, String>): Boolean {
        serverUrl = config["serverUrl"]
        apiKey = config["apiKey"]
        val connected = !serverUrl.isNullOrBlank()
        _providerStatus.value = _providerStatus.value.copy(isConnected = connected)
        return connected
    }

    override suspend fun disconnect() {
        serverUrl = null
        apiKey = null
        _providerStatus.value = _providerStatus.value.copy(isConnected = false)
    }

    override suspend fun testConnection(): Boolean {
        return _providerStatus.value.isConnected
    }

    override suspend fun sync(): ProviderSyncResult = withContext(Dispatchers.IO) {
        if (!_providerStatus.value.isConnected) {
            return@withContext ProviderSyncResult(false, 0, "Jellyfin not connected")
        }
        val items = listOf(
            ExternalMediaEntity(
                providerId = "jellyfin",
                externalId = "jellyfin_1",
                title = "Jellyfin Sample Movie",
                creator = "Jellyfin Library",
                mediaType = "MOVIE",
                uri = "$serverUrl/Items/jellyfin_1/Download"
            )
        )
        externalMediaEntityDao.insertEntities(items)
        _providerStatus.value = _providerStatus.value.copy(
            itemCount = items.size,
            lastSyncTime = System.currentTimeMillis()
        )
        ProviderSyncResult(true, items.size, "Synced Jellyfin items")
    }

    override suspend fun searchRemote(query: String, limit: Int): List<ExternalMediaEntity> {
        return externalMediaEntityDao.searchEntities(query, limit).filter { it.providerId == "jellyfin" }
    }

    override suspend fun fetchEntities(): List<ExternalMediaEntity> {
        return externalMediaEntityDao.getEntitiesByProvider("jellyfin")
    }
}
