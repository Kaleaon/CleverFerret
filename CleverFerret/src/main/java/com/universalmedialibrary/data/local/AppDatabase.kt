package com.universalmedialibrary.data.local

import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import android.content.Context
import com.universalmedialibrary.data.local.dao.*
import com.universalmedialibrary.data.local.entity.*
import com.universalmedialibrary.data.local.dao.PlexServerDao
import com.universalmedialibrary.data.local.entity.podcast.PodcastEntity
import com.universalmedialibrary.data.local.entity.podcast.PodcastEpisodeEntity
import com.universalmedialibrary.data.local.entity.podcast.PodcastSubscriptionEntity
import com.universalmedialibrary.data.local.entity.podcast.PodcastChapterEntity
import com.universalmedialibrary.data.local.converters.AudioChapterListConverter
import com.universalmedialibrary.data.Tag
import com.universalmedialibrary.data.crdt.CrdtOperationRecord
import com.universalmedialibrary.data.crdt.CrdtTypeConverters


/**
 * CleverFerret Universal Media Library Database
 *
 * Modern Room database implementation supporting all media types with metadata,
 * progress tracking, bookmarks, and external service integration.
 */
@Database(
    entities = [
        // Core entities only for now
          Library::class,
          LibraryScanSettings::class,
        MediaItem::class,
        MetadataCommon::class,
        MetadataBook::class,
        MetadataMovie::class,
          MetadataMusicTrack::class,
          ListenHistoryEntry::class,
          ExtendedMetadata::class,

        // Essential system entities
        APIKey::class,
        Bookmark::class,
        ReadingProgress::class,
        ReadingSession::class,

        // Person, Series, Album, and Genre entities for metadata
        People::class,
        ItemPersonRole::class,
        Series::class,
        Album::class,
        Genre::class,
        ItemGenre::class,

        // Playlists
        Playlist::class,
        PlaylistItem::class,

        // Unified Collections
        UnifiedCollection::class,
        ItemCollection::class,

        // Unified playback queues
        PlaybackQueue::class,
        QueueItem::class,
        PlaybackSession::class,

        // Podcasts
        PodcastEntity::class,
        PodcastEpisodeEntity::class,
        PodcastSubscriptionEntity::class,
        PodcastChapterEntity::class,

        // Radio
        RadioStation::class,
        // Maintenance proposals
        MaintenanceChange::class,

        // Emby/Jellyfin/YAACC servers
        EmbyServer::class,
        JellyfinServer::class,
        YaaccServer::class,

        // Sharing
        SharedLink::class,

        // Fanfiction/Story Management
        DownloadedStory::class,
        StoryUpdate::class,

        // Plex Integration
        PlexServer::class,
        PlexMediaItem::class,
        PlexProgress::class,
        PlexRating::class,
        PlexCollection::class,
        PlexCollectionItem::class,
        PlexTag::class,
        PlexMediaTag::class,

        // Reader enhancements
        TextAnnotation::class,
        SearchIndex::class,
        ReadingStatistics::class,
        ReaderSettingsEntity::class,
        BookReaderSettingsEntity::class,
        // Advanced reader data
        BookSource::class,
        BookChapter::class,
        EnhancedAnnotation::class,
        AnnotationCard::class,
        ReadingAnalyticsEntry::class,
        ReadingSessionLog::class,
        ReaderAIInsight::class,

        // Settings
        GeneralSettingsEntity::class,
        SecuritySettingsEntity::class,
        ApiSettingsEntity::class,

        // Unified tagging
        UnifiedTag::class,
        ItemTag::class,

        // Simple tagging
        Tag::class,

        // Comic panel detection and translation
        ComicPanelData::class,
        ComicTranslation::class,
        ComicReadingSession::class,

        // OPDS catalog support
        OPDSCatalog::class,
        OPDSDownload::class,

        // Comic Translation Cache (Gemini AI)
        ComicTranslationCache::class,

        // Calibre Features
        FanfictionStoryEntity::class,
        AudiobookEntity::class,

        // Search history
        SearchHistory::class,
        SavedSearchEntity::class,

        // OCR cache
        OcrCacheEntity::class,
        PdfOcrCacheEntity::class,

        // Ambient sound features
        AmbientSound::class,
        AmbientPlaylist::class,
        AmbientReadingSession::class,

        // Audio pack features
        AudioPack::class,
        AudioPackSound::class,

        // Audio analytics and multi-room sync
        AudioWaveform::class,
        AudioSyncServer::class,
        AudioSyncClient::class,
        AudioSyncGroup::class,
        AudioStream::class,
        SyncStatistics::class,

        // Collaborative playlist sharing
        CollaborativeSession::class,
        SessionClient::class,
        SessionQueueItem::class,
        SessionVote::class,

        // Dictionary
        DictionaryEntry::class,

        // Enhanced Tag System
        TagHierarchy::class,
        TagSynonym::class,
        TagCategory::class,
        TagCategoryAssignment::class,
        SmartTagRule::class,
        TagAnalytics::class,
        RelatedTag::class,

        // Smart Collections
        SmartCollectionRule::class,
        SmartCollectionCache::class,
        DismissedSuggestion::class,

        // Staged Metadata Candidates & User Metadata Overrides
        StagedMetadataCandidate::class,
        UserMetadataOverrideEntity::class,

        // FTS Virtual Table
        MediaFtsEntity::class,

        // Media Stream Cache
        MediaCacheItem::class,

        // Custom Font Registry
        CustomFontEntity::class,

        // Unified Integration External Media Entities
        ExternalMediaEntity::class,

        // Remote Sync Queue Mutation
        RemoteSyncMutation::class,

        // CRDT Operation Journal
        CrdtOperationRecord::class,

        // Progress Sync Journal & Per-Server Sync Cursors / Remote Item Mappings
        ProgressSyncJournal::class,
        RemoteSyncCursor::class,
        RemoteItemMapping::class,

        // Centralized Cross-Media Progress
        MediaProgress::class,

        // Persistent Scan Checkpoint Store
        ScanSession::class,
        ScanWorkItem::class,
        ScanCursorCheckpoint::class,
        ScanMutationJournal::class

    ],
    version = 60,
    exportSchema = false
)
@TypeConverters(
    Converters::class,
    AudioChapterListConverter::class,
    AmbientSoundConverters::class,
    AudioPackConverters::class,
    CollaborativeSessionConverters::class,
    CrdtTypeConverters::class
)
abstract class AppDatabase : RoomDatabase() {


    // Core DAOs

    abstract fun libraryDao(): LibraryDao
    abstract fun libraryScanSettingsDao(): LibraryScanSettingsDao
    abstract fun apiKeyDao(): APIKeyDao
    abstract fun mediaItemDao(): MediaItemDao
    abstract fun mediaFtsDao(): MediaFtsDao
    abstract fun mediaCacheDao(): MediaCacheDao
    abstract fun externalMediaEntityDao(): ExternalMediaEntityDao
    abstract fun metadataDao(): MetadataDao
    abstract fun stagedMetadataCandidateDao(): StagedMetadataCandidateDao
    abstract fun userMetadataOverrideDao(): UserMetadataOverrideDao
    abstract fun extendedMetadataDao(): ExtendedMetadataDao
    abstract fun listenHistoryDao(): ListenHistoryDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun readingProgressDao(): ReadingProgressDao
    abstract fun mediaProgressDao(): MediaProgressDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun playbackQueueDao(): PlaybackQueueDao
    abstract fun queueItemDao(): QueueItemDao
    abstract fun playbackSessionDao(): PlaybackSessionDao
    abstract fun unifiedCollectionDao(): UnifiedCollectionDao
    abstract fun maintenanceChangeDao(): MaintenanceChangeDao
    abstract fun embyServerDao(): EmbyServerDao
    abstract fun jellyfinServerDao(): JellyfinServerDao
    abstract fun yaaccServerDao(): YaaccServerDao
    abstract fun sharedLinkDao(): SharedLinkDao
    abstract fun dictionaryDao(): DictionaryDao

    // Podcast DAOs
    abstract fun podcastDao(): PodcastDao
    abstract fun podcastEpisodeDao(): PodcastEpisodeDao
    abstract fun podcastSubscriptionDao(): PodcastSubscriptionDao
    abstract fun podcastChapterDao(): PodcastChapterDao

    // Radio DAO
    abstract fun radioStationDao(): RadioStationDao

    // Story Management DAOs
    abstract fun downloadedStoryDao(): DownloadedStoryDao
    abstract fun storyUpdateDao(): StoryUpdateDao

    // Plex DAOs
    abstract fun plexServerDao(): PlexServerDao
    abstract fun plexMediaItemDao(): PlexMediaItemDao
    abstract fun plexSyncDao(): PlexSyncDao
    abstract fun remoteSyncMutationDao(): RemoteSyncMutationDao

    // Reader enhancement DAOs
    abstract fun annotationDao(): AnnotationDao
    abstract fun enhancedAnnotationDao(): EnhancedAnnotationDao
    abstract fun bookSourceDao(): BookSourceDao
    abstract fun bookChapterDao(): BookChapterDao
    abstract fun readerSettingsDao(): ReaderSettingsDao
    abstract fun customFontDao(): CustomFontDao
    abstract fun searchIndexDao(): SearchIndexDao
    abstract fun readingStatisticsDao(): ReadingStatisticsDao
    abstract fun readingAnalyticsDao(): ReadingAnalyticsDao

    // Tag DAO
    abstract fun tagDao(): TagDao
    
    // Unified Tag DAO
    abstract fun unifiedTagDao(): UnifiedTagDao
    
    // Comic Panel DAO
    abstract fun comicPanelDao(): ComicPanelDao
    
    // OPDS Catalog DAO
    abstract fun opdsCatalogDao(): OPDSCatalogDao
    
    // Comic Translation Cache DAO
    abstract fun comicTranslationCacheDao(): ComicTranslationCacheDao

    // Settings DAOs
    abstract fun generalSettingsDao(): GeneralSettingsDao
    abstract fun securitySettingsDao(): SecuritySettingsDao
    abstract fun apiSettingsDao(): ApiSettingsDao

    // Calibre Features DAOs
    abstract fun fanfictionDao(): FanfictionDao
    abstract fun audiobookDao(): AudiobookDao

    // Search History DAO
    abstract fun searchHistoryDao(): SearchHistoryDao
    
    // Ambient Sound DAO
    abstract fun ambientSoundDao(): AmbientSoundDao
    abstract fun audioWaveformDao(): AudioWaveformDao
    abstract fun audioSyncServerDao(): AudioSyncServerDao
    abstract fun audioSyncClientDao(): AudioSyncClientDao
    abstract fun audioSyncGroupDao(): AudioSyncGroupDao
    abstract fun audioStreamDao(): AudioStreamDao
    abstract fun syncStatisticsDao(): SyncStatisticsDao
    
    // Audio Pack DAO
    abstract fun audioPackDao(): AudioPackDao

    // OCR Cache DAO
    abstract fun ocrCacheDao(): OcrCacheDao
    abstract fun pdfOcrCacheDao(): PdfOcrCacheDao

    // Collaborative Session DAO
    abstract fun collaborativeSessionDao(): CollaborativeSessionDao

    // CRDT Operation Journal DAO
    abstract fun crdtOperationJournalDao(): CrdtOperationJournalDao

    // Progress Sync Journal & Remote Sync Cursor / Item Mapping DAOs
    abstract fun progressSyncJournalDao(): ProgressSyncJournalDao
    abstract fun remoteSyncCursorDao(): RemoteSyncCursorDao
    abstract fun remoteItemMappingDao(): RemoteItemMappingDao

    // Enhanced Tag System DAOs
    abstract fun tagHierarchyDao(): TagHierarchyDao
    abstract fun smartCollectionDao(): SmartCollectionDao

    // Persistent Scan Checkpoint Store DAO
    abstract fun scanCheckpointDao(): ScanCheckpointDao


    companion object {
        const val DATABASE_NAME = "universal-media-library.db"

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val appContext = context.applicationContext
                val keyManager = DatabaseKeyManager(appContext)
                val passphrase = keyManager.getPassphrase()
                SQLCipherDatabaseMigration.migrateIfNeeded(appContext, DATABASE_NAME, passphrase)

                val factory = SupportOpenHelperFactory(passphrase)

                val instance = Room.databaseBuilder(
                    appContext,
                    AppDatabase::class.java,
                    DATABASE_NAME
                )
                    .openHelperFactory(factory)
                    .addMigrations(
                        AppDatabaseMigrations.MIGRATION_20_21,
                        AppDatabaseMigrations.MIGRATION_21_22,
                        AppDatabaseMigrations.MIGRATION_22_23,
                        AppDatabaseMigrations.MIGRATION_23_24,
                        AppDatabaseMigrations.MIGRATION_24_25,
                        AppDatabaseMigrations.MIGRATION_25_26,
                        AppDatabaseMigrations.MIGRATION_26_27,
                        AppDatabaseMigrations.MIGRATION_27_28,
                        AppDatabaseMigrations.MIGRATION_28_29,
                        AppDatabaseMigrations.MIGRATION_29_30,
                        AppDatabaseMigrations.MIGRATION_30_31,
                        AppDatabaseMigrations.MIGRATION_31_32,
                        AppDatabaseMigrations.MIGRATION_32_33,
                        AppDatabaseMigrations.MIGRATION_33_34,
                        AppDatabaseMigrations.MIGRATION_34_35,
                        AppDatabaseMigrations.MIGRATION_35_36,
                        AppDatabaseMigrations.MIGRATION_36_37,
                        AppDatabaseMigrations.MIGRATION_37_38,
                        AppDatabaseMigrations.MIGRATION_38_39,
                        AppDatabaseMigrations.MIGRATION_42_43,
                        AppDatabaseMigrations.MIGRATION_43_44,
                        AppDatabaseMigrations.MIGRATION_44_45,
                        AppDatabaseMigrations.MIGRATION_45_46,
                        AppDatabaseMigrations.MIGRATION_46_47,
                        AppDatabaseMigrations.MIGRATION_47_48,
                        AppDatabaseMigrations.MIGRATION_48_49,
                        AppDatabaseMigrations.MIGRATION_49_50,
                        AppDatabaseMigrations.MIGRATION_50_51,
                        AppDatabaseMigrations.MIGRATION_51_52,
                        AppDatabaseMigrations.MIGRATION_52_53,
                        AppDatabaseMigrations.MIGRATION_53_54,
                        AppDatabaseMigrations.MIGRATION_54_55,
                        AppDatabaseMigrations.MIGRATION_55_56,
                        AppDatabaseMigrations.MIGRATION_56_57,
                        AppDatabaseMigrations.MIGRATION_57_58,
                        AppDatabaseMigrations.MIGRATION_58_59,
                        AppDatabaseMigrations.MIGRATION_59_60
                    )
                    .addCallback(MediaFtsTriggerInstaller.createRoomCallback())
                .fallbackToDestructiveMigration() // Fallback for unexpected migrations only
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
