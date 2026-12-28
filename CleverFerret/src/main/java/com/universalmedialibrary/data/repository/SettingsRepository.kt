package com.universalmedialibrary.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.universalmedialibrary.data.settings.*
import com.universalmedialibrary.ui.theme.CleverFerretTheme
import com.universalmedialibrary.data.settings.MiniPlayerBackgroundMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "cleverferret_settings")

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true }

    private object PreferencesKeys {
        val THEME = stringPreferencesKey("theme")
        val DARK_MODE = booleanPreferencesKey("dark_mode")
        val AUTO_DOWNLOAD_PODCASTS = booleanPreferencesKey("auto_download_podcasts")
        val WIFI_ONLY_DOWNLOADS = booleanPreferencesKey("wifi_only_downloads")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val API_SETTINGS = stringPreferencesKey("api_settings")
        val CACHE_LOCATION = stringPreferencesKey("cache_location")
        val MAX_CACHE_SIZE_MB = stringPreferencesKey("max_cache_size_mb")
        val BOTTOM_GEAR_POSITION = stringPreferencesKey("bottom_gear_position")
        val MINI_PLAYER_BACKGROUND = stringPreferencesKey("mini_player_background")
        val BOTTOM_BAR_CONFIG = stringPreferencesKey("bottom_bar_config")
        val REDUCE_MOTION = booleanPreferencesKey("reduce_motion")
        val HOME_QUICK_ACCESS_CONFIG = stringPreferencesKey("home_quick_access_config")
        val SHOW_DEBUG_BUG_BUTTON = booleanPreferencesKey("show_debug_bug_button")
        val IMPORT_SORTER_INPUT_URI = stringPreferencesKey("import_sorter_input_uri")
        val IMPORT_SORTER_OUTPUT_URI = stringPreferencesKey("import_sorter_output_uri")
        val IMPORT_SORTER_MOVE_FILES = booleanPreferencesKey("import_sorter_move_files")
        val IMPORT_SORTER_REMOVE_EMPTY = booleanPreferencesKey("import_sorter_remove_empty_folders")
        val IMPORT_SORTER_REVIEW = booleanPreferencesKey("import_sorter_review_questionable")
        val IMPORT_SORTER_BACKGROUND = booleanPreferencesKey("import_sorter_run_in_background")
        val IMPORT_SORTER_CONFLICT = stringPreferencesKey("import_sorter_conflict_strategy")
        val IMPORT_SORTER_PROFILE = stringPreferencesKey("import_sorter_profile")
        val IMPORT_SORTER_USE_ONLINE_METADATA = booleanPreferencesKey("import_sorter_use_online_metadata")
        val IMPORT_SORTER_PREVENT_DUPLICATES = booleanPreferencesKey("import_sorter_prevent_duplicates")
        val IMPORT_SORTER_DUPLICATE_STRATEGY = stringPreferencesKey("import_sorter_duplicate_strategy")

        // Library auto-scan (WorkManager-driven)
        val AUTO_SCAN_ENABLED = booleanPreferencesKey("auto_scan_enabled")
        val AUTO_SCAN_INTERVAL_HOURS = stringPreferencesKey("auto_scan_interval_hours")
        val AUTO_SCAN_WIFI_ONLY = booleanPreferencesKey("auto_scan_wifi_only")

        // Remote server periodic sync (WorkManager-driven)
        val REMOTE_SYNC_ENABLED = booleanPreferencesKey("remote_sync_enabled")
        val REMOTE_SYNC_INTERVAL_MINUTES = stringPreferencesKey("remote_sync_interval_minutes")
        val REMOTE_SYNC_WIFI_ONLY = booleanPreferencesKey("remote_sync_wifi_only")

        // Metadata
        val OFFLINE_ONLY_MODE = booleanPreferencesKey("offline_only_mode")
        val AUTO_FETCH_METADATA = booleanPreferencesKey("auto_fetch_metadata")
        val PREFER_EMBEDDED_METADATA = booleanPreferencesKey("prefer_embedded_metadata")

        // Privacy
        val PRIVACY_SAVE_HISTORY = booleanPreferencesKey("privacy_save_history")
        val PRIVACY_SEND_ANALYTICS = booleanPreferencesKey("privacy_send_analytics")

        // Casting
        val CASTING_ENABLED = booleanPreferencesKey("casting_enabled")
        val SHOW_HOME_ONBOARDING_TIPS = booleanPreferencesKey("show_home_onboarding_tips")
        val HAS_COMPLETED_ONBOARDING = booleanPreferencesKey("has_completed_onboarding")

        // Scheduled local SAF backups
        val SCHEDULED_BACKUP_ENABLED = booleanPreferencesKey("scheduled_backup_enabled")
        val SCHEDULED_BACKUP_TREE_URI = stringPreferencesKey("scheduled_backup_tree_uri")
        val SCHEDULED_BACKUP_INTERVAL_HOURS = intPreferencesKey("scheduled_backup_interval_hours")
        val SCHEDULED_BACKUP_RETENTION_COUNT = intPreferencesKey("scheduled_backup_retention_count")
        val SCHEDULED_BACKUP_INCLUDE_API_KEYS = booleanPreferencesKey("scheduled_backup_include_api_keys")
        val SCHEDULED_BACKUP_LAST_RUN_TIME = longPreferencesKey("scheduled_backup_last_run_time")
        val SCHEDULED_BACKUP_LAST_STATUS = stringPreferencesKey("scheduled_backup_last_status")
    }

    val themeFlow: Flow<CleverFerretTheme> = context.dataStore.data.map { preferences ->
        val themeName = preferences[PreferencesKeys.THEME] ?: CleverFerretTheme.NAVY_GOLD.name
        try {
            CleverFerretTheme.valueOf(themeName)
        } catch (e: IllegalArgumentException) {
            CleverFerretTheme.NAVY_GOLD
        }
    }

    val darkModeFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.DARK_MODE] ?: true
    }

    val autoDownloadPodcastsFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.AUTO_DOWNLOAD_PODCASTS] ?: false
    }

    val wifiOnlyDownloadsFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.WIFI_ONLY_DOWNLOADS] ?: true
    }

    val notificationsEnabledFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.NOTIFICATIONS_ENABLED] ?: true
    }

    val apiSettingsFlow: Flow<ApiSettings> = context.dataStore.data.map { preferences ->
        val settingsJson = preferences[PreferencesKeys.API_SETTINGS]
        if (settingsJson != null) {
            try {
                json.decodeFromString<ApiSettings>(settingsJson)
            } catch (e: Exception) {
                ApiSettings()
            }
        } else {
            ApiSettings()
        }
    }

    val cacheLocationFlow: Flow<CacheLocation> = context.dataStore.data.map { preferences ->
        val location = preferences[PreferencesKeys.CACHE_LOCATION] ?: CacheLocation.INTERNAL.name
        try {
            CacheLocation.valueOf(location)
        } catch (e: IllegalArgumentException) {
            CacheLocation.INTERNAL
        }
    }

    val maxCacheSizeMBFlow: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.MAX_CACHE_SIZE_MB]?.toIntOrNull() ?: 500
    }

    val bottomGearPositionFlow: Flow<BottomGearPosition> = context.dataStore.data.map { preferences ->
        BottomGearPosition.fromString(preferences[PreferencesKeys.BOTTOM_GEAR_POSITION])
    }

    val miniPlayerBackgroundModeFlow: Flow<MiniPlayerBackgroundMode> = context.dataStore.data.map { preferences ->
        MiniPlayerBackgroundMode.fromName(preferences[PreferencesKeys.MINI_PLAYER_BACKGROUND])
    }

    val bottomBarPreferencesFlow: Flow<BottomBarPreferences> = context.dataStore.data.map { preferences ->
        val configJson = preferences[PreferencesKeys.BOTTOM_BAR_CONFIG]
        if (configJson.isNullOrBlank()) {
            BottomBarPreferences.Default
        } else {
            runCatching { json.decodeFromString<BottomBarPreferences>(configJson) }
                .getOrDefault(BottomBarPreferences.Default)
        }
    }

    val quickAccessPreferencesFlow: Flow<QuickAccessPreferences> = context.dataStore.data.map { preferences ->
        val configJson = preferences[PreferencesKeys.HOME_QUICK_ACCESS_CONFIG]
        if (configJson.isNullOrBlank()) {
            QuickAccessPreferences.Default
        } else {
            runCatching { json.decodeFromString<QuickAccessPreferences>(configJson) }
                .getOrDefault(QuickAccessPreferences.Default)
        }
    }

    val showDebugBugButtonFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SHOW_DEBUG_BUG_BUTTON] ?: true // Default to shown in debug builds
    }

    val reduceMotionFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.REDUCE_MOTION] ?: false
    }

    val importSorterInputUriFlow: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.IMPORT_SORTER_INPUT_URI]
    }

    val importSorterOutputUriFlow: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.IMPORT_SORTER_OUTPUT_URI]
    }

    val importSorterMoveFilesFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.IMPORT_SORTER_MOVE_FILES] ?: false
    }

    val importSorterRemoveEmptyFoldersFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.IMPORT_SORTER_REMOVE_EMPTY] ?: true
    }

    val importSorterReviewQuestionableFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.IMPORT_SORTER_REVIEW] ?: true
    }

    val importSorterRunInBackgroundFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.IMPORT_SORTER_BACKGROUND] ?: true
    }

    val importSorterConflictStrategyFlow: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.IMPORT_SORTER_CONFLICT] ?: "RENAME"
    }

    val importSorterProfileFlow: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.IMPORT_SORTER_PROFILE] ?: "DEFAULT"
    }

    val importSorterUseOnlineMetadataFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.IMPORT_SORTER_USE_ONLINE_METADATA] ?: false
    }

    val importSorterPreventDuplicatesFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.IMPORT_SORTER_PREVENT_DUPLICATES] ?: true
    }

    val importSorterDuplicateStrategyFlow: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.IMPORT_SORTER_DUPLICATE_STRATEGY] ?: "SKIP"
    }

    // ===== Auto-scan =====
    val autoScanEnabledFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.AUTO_SCAN_ENABLED] ?: false
    }

    val autoScanIntervalHoursFlow: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.AUTO_SCAN_INTERVAL_HOURS]?.toIntOrNull()?.coerceAtLeast(1) ?: 24
    }

    val autoScanWifiOnlyFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.AUTO_SCAN_WIFI_ONLY] ?: true
    }

    // ===== Remote server periodic sync =====
    val remoteSyncEnabledFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.REMOTE_SYNC_ENABLED] ?: true
    }

    val remoteSyncIntervalMinutesFlow: Flow<Long> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.REMOTE_SYNC_INTERVAL_MINUTES]
            ?.toLongOrNull()
            ?.coerceAtLeast(MIN_REMOTE_SYNC_INTERVAL_MINUTES)
            ?: DEFAULT_REMOTE_SYNC_INTERVAL_MINUTES
    }

    val remoteSyncWifiOnlyFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.REMOTE_SYNC_WIFI_ONLY] ?: false
    }

    // ===== Metadata =====
    val offlineOnlyModeFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.OFFLINE_ONLY_MODE] ?: false
    }

    val autoFetchMetadataFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.AUTO_FETCH_METADATA] ?: false
    }

    val preferEmbeddedMetadataFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PREFER_EMBEDDED_METADATA] ?: true
    }

    // ===== Privacy =====
    val privacySaveHistoryFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PRIVACY_SAVE_HISTORY] ?: true
    }

    val privacySendAnalyticsFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.PRIVACY_SEND_ANALYTICS] ?: false
    }

    // ===== Casting =====
    val castingEnabledFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.CASTING_ENABLED] ?: true
    }

    val showHomeOnboardingTipsFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SHOW_HOME_ONBOARDING_TIPS] ?: true
    }

    val hasCompletedOnboardingFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.HAS_COMPLETED_ONBOARDING] ?: false
    }

    val onboardingCompletedFlow: Flow<Boolean> = hasCompletedOnboardingFlow

    suspend fun setTheme(palette: CleverFerretTheme) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.THEME] = palette.name
        }
    }

    suspend fun setDarkMode(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.DARK_MODE] = enabled
        }
    }

    suspend fun setAutoDownloadPodcasts(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_DOWNLOAD_PODCASTS] = enabled
        }
    }

    suspend fun setWifiOnlyDownloads(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.WIFI_ONLY_DOWNLOADS] = enabled
        }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.NOTIFICATIONS_ENABLED] = enabled
        }
    }

    suspend fun setApiSettings(settings: ApiSettings) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.API_SETTINGS] = json.encodeToString(settings)
        }
    }

    suspend fun setCacheLocation(location: CacheLocation) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.CACHE_LOCATION] = location.name
        }
    }

    suspend fun setMaxCacheSizeMB(sizeMB: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.MAX_CACHE_SIZE_MB] = sizeMB.toString()
        }
    }

    suspend fun setBottomGearPosition(position: BottomGearPosition) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.BOTTOM_GEAR_POSITION] = position.name
        }
    }

    suspend fun setMiniPlayerBackgroundMode(mode: MiniPlayerBackgroundMode) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.MINI_PLAYER_BACKGROUND] = mode.name
        }
    }

    suspend fun setBottomBarPreferences(preferencesValue: BottomBarPreferences) {
        context.dataStore.edit { preferences ->
            if (preferencesValue == BottomBarPreferences.Default) {
                preferences.remove(PreferencesKeys.BOTTOM_BAR_CONFIG)
            } else {
                preferences[PreferencesKeys.BOTTOM_BAR_CONFIG] = json.encodeToString(preferencesValue)
            }
        }
    }

    suspend fun setQuickAccessPreferences(preferencesValue: QuickAccessPreferences) {
        context.dataStore.edit { preferences ->
            if (preferencesValue == QuickAccessPreferences.Default) {
                preferences.remove(PreferencesKeys.HOME_QUICK_ACCESS_CONFIG)
            } else {
                preferences[PreferencesKeys.HOME_QUICK_ACCESS_CONFIG] = json.encodeToString(preferencesValue)
            }
        }
    }

    suspend fun setShowDebugBugButton(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SHOW_DEBUG_BUG_BUTTON] = enabled
        }
    }

    suspend fun setReduceMotion(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.REDUCE_MOTION] = enabled
        }
    }

    suspend fun setImportSorterInputUri(uri: String?) {
        context.dataStore.edit { preferences ->
            if (uri.isNullOrBlank()) preferences.remove(PreferencesKeys.IMPORT_SORTER_INPUT_URI)
            else preferences[PreferencesKeys.IMPORT_SORTER_INPUT_URI] = uri
        }
    }

    suspend fun setImportSorterOutputUri(uri: String?) {
        context.dataStore.edit { preferences ->
            if (uri.isNullOrBlank()) preferences.remove(PreferencesKeys.IMPORT_SORTER_OUTPUT_URI)
            else preferences[PreferencesKeys.IMPORT_SORTER_OUTPUT_URI] = uri
        }
    }

    // ===== Auto-scan setters =====
    suspend fun setAutoScanEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_SCAN_ENABLED] = enabled
        }
    }

    suspend fun setAutoScanIntervalHours(hours: Int) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_SCAN_INTERVAL_HOURS] = hours.coerceAtLeast(1).toString()
        }
    }

    suspend fun setAutoScanWifiOnly(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_SCAN_WIFI_ONLY] = enabled
        }
    }

    // ===== Remote server periodic sync setters =====
    suspend fun setRemoteSyncEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.REMOTE_SYNC_ENABLED] = enabled
        }
    }

    suspend fun setRemoteSyncIntervalMinutes(intervalMinutes: Long) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.REMOTE_SYNC_INTERVAL_MINUTES] =
                intervalMinutes.coerceAtLeast(MIN_REMOTE_SYNC_INTERVAL_MINUTES).toString()
        }
    }

    suspend fun setRemoteSyncWifiOnly(wifiOnly: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.REMOTE_SYNC_WIFI_ONLY] = wifiOnly
        }
    }

    // ===== Metadata setters =====
    suspend fun setOfflineOnlyMode(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.OFFLINE_ONLY_MODE] = enabled
        }
    }

    suspend fun setAutoFetchMetadata(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_FETCH_METADATA] = enabled
        }
    }

    suspend fun setPreferEmbeddedMetadata(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PREFER_EMBEDDED_METADATA] = enabled
        }
    }

    // ===== Privacy setters =====
    suspend fun setPrivacySaveHistory(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PRIVACY_SAVE_HISTORY] = enabled
        }
    }

    suspend fun setPrivacySendAnalytics(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.PRIVACY_SEND_ANALYTICS] = enabled
        }
    }

    // ===== Casting setters =====
    suspend fun setCastingEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.CASTING_ENABLED] = enabled
        }
    }

    suspend fun setShowHomeOnboardingTips(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SHOW_HOME_ONBOARDING_TIPS] = enabled
        }
    }

    suspend fun setHasCompletedOnboarding(completed: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.HAS_COMPLETED_ONBOARDING] = completed
        }
    }

    suspend fun setInitialScanStarted(started: Boolean) {
        setHasCompletedOnboarding(started)
    }

    suspend fun setImportSorterMoveFiles(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.IMPORT_SORTER_MOVE_FILES] = enabled
        }
    }

    suspend fun setImportSorterRemoveEmptyFolders(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.IMPORT_SORTER_REMOVE_EMPTY] = enabled
        }
    }

    suspend fun setImportSorterReviewQuestionable(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.IMPORT_SORTER_REVIEW] = enabled
        }
    }

    suspend fun setImportSorterRunInBackground(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.IMPORT_SORTER_BACKGROUND] = enabled
        }
    }

    suspend fun setImportSorterConflictStrategy(strategy: String) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.IMPORT_SORTER_CONFLICT] = strategy
        }
    }

    suspend fun setImportSorterProfile(profile: String) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.IMPORT_SORTER_PROFILE] = profile
        }
    }

    suspend fun setImportSorterUseOnlineMetadata(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.IMPORT_SORTER_USE_ONLINE_METADATA] = enabled
        }
    }

    suspend fun setImportSorterPreventDuplicates(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.IMPORT_SORTER_PREVENT_DUPLICATES] = enabled
        }
    }

    suspend fun setImportSorterDuplicateStrategy(strategy: String) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.IMPORT_SORTER_DUPLICATE_STRATEGY] = strategy
        }
    }

    // ===== Scheduled Local SAF Backups =====
    val scheduledBackupEnabledFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SCHEDULED_BACKUP_ENABLED] ?: false
    }

    val scheduledBackupTreeUriFlow: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SCHEDULED_BACKUP_TREE_URI]
    }

    val scheduledBackupIntervalHoursFlow: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SCHEDULED_BACKUP_INTERVAL_HOURS] ?: DEFAULT_SCHEDULED_BACKUP_INTERVAL_HOURS
    }

    val scheduledBackupRetentionCountFlow: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SCHEDULED_BACKUP_RETENTION_COUNT] ?: DEFAULT_SCHEDULED_BACKUP_RETENTION_COUNT
    }

    val scheduledBackupIncludeApiKeysFlow: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SCHEDULED_BACKUP_INCLUDE_API_KEYS] ?: false
    }

    val scheduledBackupLastRunTimeFlow: Flow<Long> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SCHEDULED_BACKUP_LAST_RUN_TIME] ?: 0L
    }

    val scheduledBackupLastStatusFlow: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[PreferencesKeys.SCHEDULED_BACKUP_LAST_STATUS]
    }

    suspend fun setScheduledBackupEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SCHEDULED_BACKUP_ENABLED] = enabled
        }
    }

    suspend fun setScheduledBackupTreeUri(uriString: String?) {
        context.dataStore.edit { preferences ->
            if (uriString.isNullOrBlank()) {
                preferences.remove(PreferencesKeys.SCHEDULED_BACKUP_TREE_URI)
            } else {
                preferences[PreferencesKeys.SCHEDULED_BACKUP_TREE_URI] = uriString
            }
        }
    }

    suspend fun setScheduledBackupIntervalHours(hours: Int) {
        val clamped = hours.coerceAtLeast(MIN_SCHEDULED_BACKUP_INTERVAL_HOURS)
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SCHEDULED_BACKUP_INTERVAL_HOURS] = clamped
        }
    }

    suspend fun setScheduledBackupRetentionCount(count: Int) {
        val clamped = count.coerceIn(MIN_SCHEDULED_BACKUP_RETENTION_COUNT, MAX_SCHEDULED_BACKUP_RETENTION_COUNT)
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SCHEDULED_BACKUP_RETENTION_COUNT] = clamped
        }
    }

    suspend fun setScheduledBackupIncludeApiKeys(include: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SCHEDULED_BACKUP_INCLUDE_API_KEYS] = include
        }
    }

    suspend fun recordScheduledBackupRun(timestampMillis: Long, statusMessage: String) {
        context.dataStore.edit { preferences ->
            preferences[PreferencesKeys.SCHEDULED_BACKUP_LAST_RUN_TIME] = timestampMillis
            preferences[PreferencesKeys.SCHEDULED_BACKUP_LAST_STATUS] = statusMessage
        }
    }

    /**
     * Export portable DataStore preferences as a string map for backup archives.
     */
    suspend fun exportPreferencesSnapshot(): Map<String, String> {
        val prefs = context.dataStore.data.first()
        val snapshot = linkedMapOf<String, String>()
        val stringKeys = listOf(
            "theme" to PreferencesKeys.THEME,
            "cache_location" to PreferencesKeys.CACHE_LOCATION,
            "max_cache_size_mb" to PreferencesKeys.MAX_CACHE_SIZE_MB
        )
        for ((name, key) in stringKeys) {
            prefs[key]?.let { snapshot[name] = it }
        }
        val booleanKeys = listOf(
            "dark_mode" to PreferencesKeys.DARK_MODE,
            "auto_download_podcasts" to PreferencesKeys.AUTO_DOWNLOAD_PODCASTS,
            "wifi_only_downloads" to PreferencesKeys.WIFI_ONLY_DOWNLOADS,
            "notifications_enabled" to PreferencesKeys.NOTIFICATIONS_ENABLED,
            "reduce_motion" to PreferencesKeys.REDUCE_MOTION,
            "offline_only_mode" to PreferencesKeys.OFFLINE_ONLY_MODE,
            "auto_fetch_metadata" to PreferencesKeys.AUTO_FETCH_METADATA,
            "prefer_embedded_metadata" to PreferencesKeys.PREFER_EMBEDDED_METADATA,
            "privacy_save_history" to PreferencesKeys.PRIVACY_SAVE_HISTORY,
            "privacy_send_analytics" to PreferencesKeys.PRIVACY_SEND_ANALYTICS,
            "casting_enabled" to PreferencesKeys.CASTING_ENABLED
        )
        for ((name, key) in booleanKeys) {
            prefs[key]?.let { snapshot[name] = it.toString() }
        }
        return snapshot
    }

    /**
     * Restore portable DataStore preferences from a backup snapshot map.
     */
    suspend fun importPreferencesSnapshot(snapshot: Map<String, String>) {
        if (snapshot.isEmpty()) return
        context.dataStore.edit { prefs ->
            applyStringPreferences(prefs, snapshot)
            applyBooleanPreferences(prefs, snapshot)
        }
    }

    private fun applyStringPreferences(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        snapshot: Map<String, String>
    ) {
        snapshot["theme"]?.let { prefs[PreferencesKeys.THEME] = it }
        snapshot["cache_location"]?.let { prefs[PreferencesKeys.CACHE_LOCATION] = it }
        snapshot["max_cache_size_mb"]?.let { prefs[PreferencesKeys.MAX_CACHE_SIZE_MB] = it }
    }

    private fun applyBooleanPreferences(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        snapshot: Map<String, String>
    ) {
        val booleanKeys = listOf(
            "dark_mode" to PreferencesKeys.DARK_MODE,
            "auto_download_podcasts" to PreferencesKeys.AUTO_DOWNLOAD_PODCASTS,
            "wifi_only_downloads" to PreferencesKeys.WIFI_ONLY_DOWNLOADS,
            "notifications_enabled" to PreferencesKeys.NOTIFICATIONS_ENABLED,
            "reduce_motion" to PreferencesKeys.REDUCE_MOTION,
            "offline_only_mode" to PreferencesKeys.OFFLINE_ONLY_MODE,
            "auto_fetch_metadata" to PreferencesKeys.AUTO_FETCH_METADATA,
            "prefer_embedded_metadata" to PreferencesKeys.PREFER_EMBEDDED_METADATA,
            "privacy_save_history" to PreferencesKeys.PRIVACY_SAVE_HISTORY,
            "privacy_send_analytics" to PreferencesKeys.PRIVACY_SEND_ANALYTICS,
            "casting_enabled" to PreferencesKeys.CASTING_ENABLED
        )
        for ((name, key) in booleanKeys) {
            snapshot[name]?.toBooleanStrictOrNull()?.let { prefs[key] = it }
        }
    }

    companion object {
        const val MIN_REMOTE_SYNC_INTERVAL_MINUTES = 15L
        const val DEFAULT_REMOTE_SYNC_INTERVAL_MINUTES = 60L
        const val DEFAULT_SCHEDULED_BACKUP_INTERVAL_HOURS = 24
        const val MIN_SCHEDULED_BACKUP_INTERVAL_HOURS = 1
        const val DEFAULT_SCHEDULED_BACKUP_RETENTION_COUNT = 5
        const val MIN_SCHEDULED_BACKUP_RETENTION_COUNT = 1
        const val MAX_SCHEDULED_BACKUP_RETENTION_COUNT = 30
    }
}

/**
 * Cache storage location options
 */
enum class CacheLocation {
    INTERNAL,  // Device internal storage
    EXTERNAL   // SD card or external storage
}
