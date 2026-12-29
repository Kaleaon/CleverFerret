package com.universalmedialibrary.di

import android.content.Context
import androidx.room.Room
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.*
import com.universalmedialibrary.data.repository.MetadataFetchRepository
import com.universalmedialibrary.data.repository.SearchRepository
import com.universalmedialibrary.data.repository.ImportExportRepository
import com.universalmedialibrary.services.metadata.RealMetadataService
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Hilt module providing database-related dependencies
 * 
 * Provides:
 * - AppDatabase instance (singleton)
 * - All DAO implementations from the database
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    // Note: provideAppDatabase and provideAPIKeyDao are provided in ServicesModule

    // Core DAOs
    @Provides
    fun provideLibraryDao(database: AppDatabase): LibraryDao {
        return database.libraryDao()
    }

      @Provides
      fun provideLibraryScanSettingsDao(database: AppDatabase): LibraryScanSettingsDao {
          return database.libraryScanSettingsDao()
      }

    @Provides
    fun provideMediaItemDao(appDatabase: AppDatabase): MediaItemDao {
        return appDatabase.mediaItemDao()
    }

    @Provides
    fun provideMediaFtsDao(appDatabase: AppDatabase): MediaFtsDao {
        return appDatabase.mediaFtsDao()
    }

    @Provides
    fun provideExternalMediaEntityDao(appDatabase: AppDatabase): ExternalMediaEntityDao {
        return appDatabase.externalMediaEntityDao()
    }

      @Provides
      fun provideListenHistoryDao(appDatabase: AppDatabase): ListenHistoryDao {
          return appDatabase.listenHistoryDao()
      }

    @Provides
    fun provideMetadataDao(database: AppDatabase): MetadataDao {
        return database.metadataDao()
    }

    @Provides
    fun provideStagedMetadataCandidateDao(database: AppDatabase): com.universalmedialibrary.data.local.dao.StagedMetadataCandidateDao {
        return database.stagedMetadataCandidateDao()
    }

    @Provides
    fun provideUserMetadataOverrideDao(database: AppDatabase): UserMetadataOverrideDao {
        return database.userMetadataOverrideDao()
    }

    @Provides
    @Singleton
    fun provideUserMetadataOverrideRepository(
        repository: com.universalmedialibrary.data.repository.RoomUserMetadataOverrideRepository
    ): com.universalmedialibrary.services.metadata.aggregation.UserMetadataOverrideRepository {
        return repository
    }

    @Provides
    fun provideBookmarkDao(database: AppDatabase): BookmarkDao {
        return database.bookmarkDao()
    }

    @Provides
    fun provideReadingProgressDao(database: AppDatabase): ReadingProgressDao {
        return database.readingProgressDao()
    }

    @Provides
    fun provideMediaProgressDao(database: AppDatabase): MediaProgressDao {
        return database.mediaProgressDao()
    }

    // Plex DAOs
    @Provides
    fun providePlexServerDao(database: AppDatabase): PlexServerDao {
        return database.plexServerDao()
    }

    @Provides
    fun providePlexMediaItemDao(database: AppDatabase): PlexMediaItemDao {
        return database.plexMediaItemDao()
    }

    @Provides
    fun providePlexSyncDao(database: AppDatabase): PlexSyncDao {
        return database.plexSyncDao()
    }

    @Provides
    fun provideRemoteSyncMutationDao(database: AppDatabase): RemoteSyncMutationDao {
        return database.remoteSyncMutationDao()
    }

    // Emby/Jellyfin/YAACC DAOs
    @Provides
    fun provideEmbyServerDao(database: AppDatabase): EmbyServerDao {
        return database.embyServerDao()
    }

    @Provides
    fun provideJellyfinServerDao(database: AppDatabase): JellyfinServerDao {
        return database.jellyfinServerDao()
    }

    @Provides
    fun provideYaaccServerDao(database: AppDatabase): YaaccServerDao {
        return database.yaaccServerDao()
    }

    // OPDS DAO
    @Provides
    fun provideOPDSCatalogDao(database: AppDatabase): OPDSCatalogDao {
        return database.opdsCatalogDao()
    }

    // Reader enhancement DAOs
    @Provides
    fun provideAnnotationDao(database: AppDatabase): AnnotationDao =
        database.annotationDao()

    @Provides
    fun provideEnhancedAnnotationDao(database: AppDatabase): EnhancedAnnotationDao =
        database.enhancedAnnotationDao()

    @Provides
    fun provideBookSourceDao(database: AppDatabase): BookSourceDao =
        database.bookSourceDao()

    @Provides
    fun provideBookChapterDao(database: AppDatabase): BookChapterDao =
        database.bookChapterDao()

    @Provides
    fun provideSearchIndexDao(database: AppDatabase): SearchIndexDao {
        return database.searchIndexDao()
    }

    @Provides
    fun provideReadingStatisticsDao(database: AppDatabase): ReadingStatisticsDao =
        database.readingStatisticsDao()

    @Provides
    fun provideReadingAnalyticsDao(database: AppDatabase): ReadingAnalyticsDao =
        database.readingAnalyticsDao()

    @Provides
    fun provideReaderSettingsDao(database: AppDatabase): ReaderSettingsDao {
        return database.readerSettingsDao()
    }

    @Provides
    fun provideCustomFontDao(database: AppDatabase): CustomFontDao {
        return database.customFontDao()
    }

    @Provides
    fun provideGeneralSettingsDao(database: AppDatabase): GeneralSettingsDao {
        return database.generalSettingsDao()
    }

    @Provides
    fun provideSecuritySettingsDao(database: AppDatabase): SecuritySettingsDao {
        return database.securitySettingsDao()
    }

    @Provides
    fun provideApiSettingsDao(database: AppDatabase): ApiSettingsDao {
        return database.apiSettingsDao()
    }

    @Provides
    fun provideComicPanelDao(database: AppDatabase): ComicPanelDao {
        return database.comicPanelDao()
    }

    /**
     * Provides the TagDao instance from the application database.
     *
     * @return The TagDao used for tag-related persistence operations.
     */
    @Provides
    fun provideTagDao(database: AppDatabase): TagDao {
        return database.tagDao()
    }

    /**
     * Exposes the SharedLinkDao from the provided AppDatabase for injection.
     *
     * @return The SharedLinkDao instance backed by the given AppDatabase.
     */
    @Provides
    fun provideSharedLinkDao(database: AppDatabase): SharedLinkDao {
        return database.sharedLinkDao()
    }

    /**
     * Exposes the UnifiedCollectionDao instance from the provided AppDatabase for dependency injection.
     *
     * @param database The app database to obtain the DAO from.
     * @return The UnifiedCollectionDao instance.
     */
    @Provides
    fun provideUnifiedCollectionDao(database: AppDatabase): UnifiedCollectionDao {
        return database.unifiedCollectionDao()
    }

    /**
     * Obtains the MaintenanceChangeDao instance from the provided AppDatabase for dependency injection.
     *
     * @param database AppDatabase instance to retrieve the DAO from.
     * @return The MaintenanceChangeDao backed by the given database.
     */
    @Provides
    fun provideMaintenanceChangeDao(database: AppDatabase): MaintenanceChangeDao {
        return database.maintenanceChangeDao()
    }

    @Provides
    fun provideExtendedMetadataDao(database: AppDatabase): ExtendedMetadataDao {
        return database.extendedMetadataDao()
    }

    // Metadata Fetch Repository
    @Provides
    @Singleton
    fun provideMetadataFetchRepository(
        unifiedMetadataFacade: com.universalmedialibrary.services.metadata.UnifiedMetadataFacade,
        mediaItemDao: MediaItemDao,
        metadataDao: MetadataDao,
        metadataStagingRepository: com.universalmedialibrary.data.repository.MetadataStagingRepository
    ): MetadataFetchRepository {
        return MetadataFetchRepository(unifiedMetadataFacade, mediaItemDao, metadataDao, metadataStagingRepository)
    }

    // Search Repository
    @Provides
    @Singleton
    fun provideSearchRepository(
        mediaItemDao: MediaItemDao,
        metadataDao: MetadataDao,
        tagDao: UnifiedTagDao,
        externalMediaEntityDao: ExternalMediaEntityDao
    ): SearchRepository {
        return SearchRepository(mediaItemDao, metadataDao, tagDao, externalMediaEntityDao)
    }

    // Import/Export Repository
    @Provides
    @Singleton
    @Suppress("LongParameterList")
    fun provideImportExportRepository(
        @ApplicationContext context: Context,
        appDatabase: AppDatabase,
        libraryDao: LibraryDao,
        mediaItemDao: MediaItemDao,
        metadataDao: MetadataDao,
        mediaProgressDao: MediaProgressDao,
        bookmarkDao: BookmarkDao,
        collectionDao: UnifiedCollectionDao,
        settingsRepository: com.universalmedialibrary.data.repository.SettingsRepository,
        settingsBackupService: com.universalmedialibrary.data.services.SettingsBackupService,
        goodreadsImportExport: com.universalmedialibrary.services.integration.goodreads.GoodreadsImportExport,
        podcastService: com.universalmedialibrary.services.podcast.PodcastService,
        podcastRepository: com.universalmedialibrary.data.repository.podcast.PodcastRepository,
        calibreImportService: com.universalmedialibrary.services.CalibreImportService,
        calibreExportService: com.universalmedialibrary.services.CalibreExportService
    ): ImportExportRepository {
        return ImportExportRepository(
            context = context,
            appDatabase = appDatabase,
            libraryDao = libraryDao,
            mediaItemDao = mediaItemDao,
            metadataDao = metadataDao,
            mediaProgressDao = mediaProgressDao,
            bookmarkDao = bookmarkDao,
            collectionDao = collectionDao,
            settingsRepository = settingsRepository,
            settingsBackupService = settingsBackupService,
            goodreadsImportExport = goodreadsImportExport,
            podcastService = podcastService,
            podcastRepository = podcastRepository,
            calibreImportService = calibreImportService,
            calibreExportService = calibreExportService
        )
    }

    // Calibre Features DAOs
    @Provides
    fun provideFanfictionDao(database: AppDatabase): FanfictionDao {
        return database.fanfictionDao()
    }

    @Provides
    fun provideAudiobookDao(database: AppDatabase): AudiobookDao {
        return database.audiobookDao()
    }

    // Story Management DAOs
    @Provides
    fun provideDownloadedStoryDao(database: AppDatabase): DownloadedStoryDao {
        return database.downloadedStoryDao()
    }

    @Provides
    fun provideStoryUpdateDao(database: AppDatabase): StoryUpdateDao {
        return database.storyUpdateDao()
    }

    // Playlist DAO
    @Provides
    fun providePlaylistDao(database: AppDatabase): PlaylistDao {
        return database.playlistDao()
    }

    // Playback DAOs
    @Provides
    fun providePlaybackQueueDao(database: AppDatabase): PlaybackQueueDao {
        return database.playbackQueueDao()
    }

    @Provides
    fun provideQueueItemDao(database: AppDatabase): QueueItemDao {
        return database.queueItemDao()
    }

    @Provides
    fun providePlaybackSessionDao(database: AppDatabase): PlaybackSessionDao {
        return database.playbackSessionDao()
    }

    // Unified Tag DAO
    @Provides
    fun provideUnifiedTagDao(database: AppDatabase): UnifiedTagDao {
        return database.unifiedTagDao()
    }
    
    // Ambient Sound DAO
    @Provides
    fun provideAmbientSoundDao(database: AppDatabase): AmbientSoundDao =
        database.ambientSoundDao()

    @Provides
    fun provideAudioWaveformDao(database: AppDatabase): AudioWaveformDao =
        database.audioWaveformDao()

    @Provides
    fun provideAudioSyncServerDao(database: AppDatabase): AudioSyncServerDao =
        database.audioSyncServerDao()

    @Provides
    fun provideAudioSyncClientDao(database: AppDatabase): AudioSyncClientDao =
        database.audioSyncClientDao()

    @Provides
    fun provideAudioSyncGroupDao(database: AppDatabase): AudioSyncGroupDao =
        database.audioSyncGroupDao()

    @Provides
    fun provideAudioStreamDao(database: AppDatabase): AudioStreamDao =
        database.audioStreamDao()

    @Provides
    fun provideSyncStatisticsDao(database: AppDatabase): SyncStatisticsDao =
        database.syncStatisticsDao()
    
    // Audio Pack DAO
    @Provides
    fun provideAudioPackDao(database: AppDatabase): AudioPackDao {
        return database.audioPackDao()
    }

    /**
     * Provides the DAO for accessing the OCR cache table.
     * The OCR cache stores results of text recognition (OCR) on media items,
     * allowing the app to avoid redundant OCR processing and improve performance.
     */
    @Provides
    fun provideOcrCacheDao(database: AppDatabase): OcrCacheDao {
        return database.ocrCacheDao()
    }

    /**
     * Provides the DAO for accessing collaborative session tables.
     * Supports collaborative playlist sharing over Chromecast and Android Auto.
     */
    @Provides
    fun provideCollaborativeSessionDao(database: AppDatabase): CollaborativeSessionDao {
        return database.collaborativeSessionDao()
    }

    /**
     * Provides the DAO for accessing dictionary entries.
     */
    @Provides
    fun provideDictionaryDao(database: AppDatabase): DictionaryDao {
        return database.dictionaryDao()
    }

    /**
     * Provides the DAO for tag hierarchy operations including
     * parent-child relationships, synonyms, and categories.
     */
    @Provides
    fun provideTagHierarchyDao(database: AppDatabase): TagHierarchyDao {
        return database.tagHierarchyDao()
    }

    /**
     * Provides the DAO for smart collection operations including
     * auto-suggested playlists, book series, and movie collections.
     */
    @Provides
    fun provideSmartCollectionDao(database: AppDatabase): SmartCollectionDao {
        return database.smartCollectionDao()
    }

    /**
     * Provides the DAO for search history operations.
     */
    @Provides
    fun provideSearchHistoryDao(database: AppDatabase): SearchHistoryDao {
        return database.searchHistoryDao()
    }

    /**
     * Provides the DAO for CRDT operation journal entries.
     */
    @Provides
    fun provideCrdtOperationJournalDao(database: AppDatabase): CrdtOperationJournalDao {
        return database.crdtOperationJournalDao()
    }

    /**
     * Provides the DAO for progress sync journal entries.
     */
    @Provides
    fun provideProgressSyncJournalDao(database: AppDatabase): com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao {
        return database.progressSyncJournalDao()
    }

    /**
     * Provides the DAO for per-server sync cursors.
     */
    @Provides
    fun provideRemoteSyncCursorDao(database: AppDatabase): RemoteSyncCursorDao {
        return database.remoteSyncCursorDao()
    }

    /**
     * Provides the DAO for local-to-remote media item mappings.
     */
    @Provides
    fun provideRemoteItemMappingDao(database: AppDatabase): RemoteItemMappingDao {
        return database.remoteItemMappingDao()
    }

    /**
     * Provides the DAO for persistent scan checkpoint store tables.
     */
    @Provides
    fun provideScanCheckpointDao(database: AppDatabase): ScanCheckpointDao {
        return database.scanCheckpointDao()
    }

    /**
     * Binds the SQLite-backed RoomIncrementalStateStore as the default IncrementalStateStore.
     */
    @Provides
    @Singleton
    fun provideIncrementalStateStore(
        roomIncrementalStateStore: com.universalmedialibrary.services.ingestion.RoomIncrementalStateStore
    ): com.universalmedialibrary.services.ingestion.IncrementalStateStore {
        return roomIncrementalStateStore
    }

}