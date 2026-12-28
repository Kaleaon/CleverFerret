package com.universalmedialibrary.services.integration.jellyfin

import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Query

import retrofit2.http.Body
import retrofit2.http.POST

interface JellyfinApi {
    @POST("Users/AuthenticateByName")
    suspend fun authenticate(@Body credentials: Map<String, String>): Response<Map<String, Any>>

    @GET("Users/Me")
    suspend fun getCurrentUser(@Header("X-Emby-Token") token: String): Response<Map<String, Any>>

    @Suppress("LongParameterList")
    @GET("Users/{userId}/Items")
    suspend fun getLibraryItems(
        @Path("userId") userId: String,
        @Header("X-Emby-Token") token: String,
        @Query("IncludeItemTypes") types: String = "Movie,Series,Book",
        @Query("StartIndex") start: Int = 0,
        @Query("Limit") limit: Int = 50,
        @Query("ParentId") parentId: String? = null
    ): Response<Map<String, Any>>

    @GET("Library/MediaFolders")
    suspend fun getLibraries(@Header("X-Emby-Token") token: String): Response<Map<String, Any>>

    @POST("Users/{userId}/Items/{itemId}/Progress")
    suspend fun updateProgress(
        @Path("userId") userId: String,
        @Path("itemId") itemId: String,
        @Header("X-Emby-Token") token: String,
        @Query("positionTicks") positionTicks: Long
    ): Response<Unit>

    @POST("Sessions/Playing/Progress")
    suspend fun reportPlaybackProgress(
        @Header("X-Emby-Token") token: String,
        @Query("ItemId") itemId: String,
        @Query("PositionTicks") positionTicks: Long,
        @Query("IsPaused") isPaused: Boolean = false
    ): Response<Unit>

    @POST("Sessions/Playing/Stopped")
    suspend fun reportPlaybackStopped(
        @Header("X-Emby-Token") token: String,
        @Query("ItemId") itemId: String,
        @Query("PositionTicks") positionTicks: Long? = null
    ): Response<Unit>

    @POST("Users/{userId}/Items/{itemId}/Rating")
    suspend fun updateRating(
        @Path("userId") userId: String,
        @Path("itemId") itemId: String,
        @Header("X-Emby-Token") token: String,
        @Query("likes") likes: Boolean? = null,
        @Query("rating") rating: Double? = null
    ): Response<Unit>
}
