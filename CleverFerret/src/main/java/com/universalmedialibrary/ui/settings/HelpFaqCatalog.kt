package com.universalmedialibrary.ui.settings

import com.universalmedialibrary.ui.media.navigation.MediaRoutes

/**
 * Offline troubleshooting FAQ entry displayed in the Help & Support hub.
 */
data class HelpFaqItem(
    val id: String,
    val category: String,
    val title: String,
    val summary: String,
    val steps: List<String>,
    val keywords: List<String>,
    val settingsRoute: String? = null,
    val settingsActionLabel: String? = null
)

/**
 * Curated offline FAQ catalog for common CleverFerret issues.
 */
object HelpFaqCatalog {

    val items: List<HelpFaqItem> = listOf(
        HelpFaqItem(
            id = "podcast_sync",
            category = "Podcasts",
            title = "Podcast feeds or episodes are not syncing",
            summary = "Refresh subscriptions, check download rules, and verify background sync.",
            steps = listOf(
                "Open Downloads & Sync settings and verify Wi-Fi-only download rules are not blocking updates.",
                "Ensure your device is not restricting CleverFerret background battery usage.",
                "Pull to refresh on the Podcasts tab to trigger an immediate feed check."
            ),
            keywords = listOf("podcast", "sync", "feed", "rss", "episode", "download", "refresh"),
            settingsRoute = "settings/downloads",
            settingsActionLabel = "Open Downloads Settings"
        ),
        HelpFaqItem(
            id = "storage_permissions",
            category = "Library & Storage",
            title = "Local books, audio, or comics are missing",
            summary = "Verify storage permissions and scanned library folders.",
            steps = listOf(
                "Open Storage settings and confirm your media folders are selected and accessible.",
                "Check Android app permissions to ensure CleverFerret has storage/media read access.",
                "Trigger a manual library scan if files were recently added outside the app."
            ),
            keywords = listOf("storage", "permission", "folder", "missing", "files", "scan", "library", "sd"),
            settingsRoute = MediaRoutes.SETTINGS_STORAGE,
            settingsActionLabel = "Open Storage Settings"
        ),
        HelpFaqItem(
            id = "playback_audio",
            category = "Playback",
            title = "Audio playback stutters or stops in the background",
            summary = "Adjust audio effects, playback settings, and battery optimization.",
            steps = listOf(
                "Open Playback & Audio Effects settings and temporarily disable heavy DSP effects to test.",
                "Allow unrestricted background activity for CleverFerret in Android system settings.",
                "If playback fails on a specific file, export diagnostic logs right after the error."
            ),
            keywords = listOf("playback", "audio", "stutter", "pause", "background", "equalizer", "exoplayer", "sound"),
            settingsRoute = MediaRoutes.SETTINGS_PLAYBACK,
            settingsActionLabel = "Open Playback Settings"
        ),
        HelpFaqItem(
            id = "media_servers",
            category = "Integrations",
            title = "Cannot connect to Plex, Jellyfin, or Calibre server",
            summary = "Check server URL, local network reachability, and credentials.",
            steps = listOf(
                "Verify the server URL includes the protocol (http:// or https://) and correct port.",
                "Confirm your phone is on the same Wi-Fi network or that remote access is enabled.",
                "Re-authenticate or verify your API token in Media Server settings."
            ),
            keywords = listOf("plex", "jellyfin", "calibre", "server", "network", "connection", "login", "opds"),
            settingsRoute = MediaRoutes.SETTINGS_MEDIA_SERVERS,
            settingsActionLabel = "Open Media Servers"
        ),
        HelpFaqItem(
            id = "auto_scan_metadata",
            category = "Library & Storage",
            title = "Book covers or metadata are not updating",
            summary = "Configure auto-scan intervals and metadata provider preferences.",
            steps = listOf(
                "Open Library & Storage hub to review Auto-Scan and Metadata provider settings.",
                "Verify an active internet connection is available when fetching covers or summaries.",
                "Use the Metadata Review Queue to approve pending metadata matches."
            ),
            keywords = listOf("metadata", "cover", "artwork", "auto-scan", "books", "author", "match"),
            settingsRoute = MediaRoutes.SETTINGS_HUB_LIBRARY,
            settingsActionLabel = "Open Library Settings"
        ),
        HelpFaqItem(
            id = "diagnostic_export",
            category = "Support",
            title = "What is included when I export diagnostic logs?",
            summary = "Exports contain device metadata, recent error breadcrumbs, and redacted app logs.",
            steps = listOf(
                "Tap Export Logs above to generate a local ZIP file completely offline.",
                "Bearer tokens, API keys, passwords, email addresses, and private file paths are automatically redacted.",
                "You choose where to share the ZIP file using the Android share sheet."
            ),
            keywords = listOf("logs", "export", "zip", "privacy", "redact", "diagnostic", "bug", "support"),
            settingsRoute = null,
            settingsActionLabel = null
        )
    )

    fun filter(query: String, source: List<HelpFaqItem> = items): List<HelpFaqItem> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return source

        val terms = trimmed.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return source.filter { item ->
            val searchable = buildString {
                append(item.category).append(' ')
                append(item.title).append(' ')
                append(item.summary).append(' ')
                append(item.steps.joinToString(" ")).append(' ')
                append(item.keywords.joinToString(" "))
            }.lowercase()
            terms.all { term -> searchable.contains(term) }
        }
    }
}
