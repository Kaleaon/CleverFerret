package com.universalmedialibrary.services.metadata

import com.universalmedialibrary.data.repository.APIKeyRepository
import com.universalmedialibrary.services.network.PerProviderRateLimiter
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Centralized API client manager for external metadata services (MusicBrainz, Google Books,
 * Open Library, TMDB, OMDb, Comic Vine). Enforces offline-only privacy guards, per-provider
 * rate limiting across all API requests, and uniform User-Agent headers.
 */
@Singleton
class CentralizedMetadataApiClient @Inject constructor(
    private val apiKeyRepository: APIKeyRepository,
    private val perProviderRateLimiter: PerProviderRateLimiter,
    private val metadataNetworkPolicy: MetadataNetworkPolicy
) {
    constructor(
        apiKeyRepository: APIKeyRepository,
        perProviderRateLimiter: PerProviderRateLimiter = PerProviderRateLimiter()
    ) : this(apiKeyRepository, perProviderRateLimiter, MetadataNetworkPolicy.permissive())

    companion object {
        const val USER_AGENT = PerProviderRateLimiter.USER_AGENT
        private const val TIMEOUT_SECONDS = 15L
    }

    private val offlinePolicyInterceptor = Interceptor { chain ->
        if (metadataNetworkPolicy.isOfflineOnlyModeBlocking()) {
            val host = chain.request().url.host
            throw OfflineModeBlockedException(
                "Blocked outbound metadata request to $host while Offline-only mode is enabled."
            )
        }
        chain.proceed(chain.request())
    }

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .addInterceptor(offlinePolicyInterceptor)
        .addInterceptor(perProviderRateLimiter)
        .addInterceptor(HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        })
        .build()

    /**
     * Executes a GET request through the shared [okHttpClient], enforcing offline-only mode,
     * rate limiting, and User-Agent headers.
     *
     * @throws OfflineModeBlockedException if Offline-only mode is active.
     */
    fun executeGet(url: String, acceptHeader: String? = null): String? {
        val requestBuilder = Request.Builder()
            .url(url)
            .get()
        if (!acceptHeader.isNullOrBlank()) {
            requestBuilder.header("Accept", acceptHeader)
        }
        okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
            return if (response.isSuccessful) response.body?.string() else null
        }
    }

    /**
     * Executes a binary GET request through the shared [okHttpClient], enforcing offline-only mode,
     * rate limiting, and User-Agent headers.
     *
     * @throws OfflineModeBlockedException if Offline-only mode is active.
     */
    fun executeGetBytes(url: String): ByteArray? {
        val request = Request.Builder()
            .url(url)
            .get()
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            return if (response.isSuccessful) response.body?.bytes() else null
        }
    }

    val googleBooksApi: GoogleBooksApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://www.googleapis.com/books/v1/")
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(GoogleBooksApi::class.java)
    }

    val openLibraryApi: OpenLibraryApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://openlibrary.org/")
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(OpenLibraryApi::class.java)
    }

    val tmdbApi: TMDBApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.themoviedb.org/3/")
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(TMDBApi::class.java)
    }

    val omdbApi: OMDbApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://www.omdbapi.com/")
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(OMDbApi::class.java)
    }

    val musicBrainzApi: MusicBrainzApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://musicbrainz.org/ws/2/")
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(MusicBrainzApi::class.java)
    }
}
