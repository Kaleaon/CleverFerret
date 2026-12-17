package com.universalmedialibrary.data

enum class MediaType {
    BOOK,
    EBOOK,  // Alias for BOOK (e-book format)
    AUDIOBOOK,
    MOVIE,
    TV_SHOW,
    DOCUMENTARY,  // Documentary films
    MUSIC,
    MUSIC_TRACK,  // Individual music track
    MUSIC_ALBUM,  // Music album
    PODCAST,
    PODCAST_EPISODE,  // Individual podcast episode
    PODCAST_SERIES,   // Podcast series
    RADIO,  // Radio stream
    MIDI,  // MIDI music file
    MUSIC_SCORE,  // Music notation/score file
    COMIC,
    MANGA,  // Japanese comics
    MAGAZINE,
    NEWSPAPER,  // Newspaper content
    JOURNAL,  // Academic journal
    NEWS_ARTICLE,  // News article
    DOCUMENT,
    REPORT,  // Business/academic report
    PRESENTATION,  // Presentation files
    ACADEMIC_PAPER,
    WEB_FICTION,
    STORY,  // Web fiction / fanfiction story
    IMAGE,  // Image file
    VIDEO,  // Generic video file
    AUDIO,  // Generic audio file
    UNKNOWN
}

fun String.toMediaTypeOrUnknown(): MediaType {
    val normalized = trim().uppercase()
    return when (normalized) {
        "TV_EPISODE" -> MediaType.TV_SHOW
        else -> MediaType.entries.firstOrNull { it.name == normalized } ?: MediaType.UNKNOWN
    }
}

fun MediaType.isAudioType(): Boolean {
    return when (this) {
        MediaType.AUDIO,
        MediaType.AUDIOBOOK,
        MediaType.MUSIC,
        MediaType.MUSIC_TRACK,
        MediaType.MUSIC_ALBUM,
        MediaType.PODCAST,
        MediaType.PODCAST_EPISODE,
        MediaType.PODCAST_SERIES,
        MediaType.RADIO,
        MediaType.MIDI -> true
        else -> false
    }
}

fun MediaType.isVideoType(): Boolean {
    return when (this) {
        MediaType.MOVIE,
        MediaType.TV_SHOW,
        MediaType.DOCUMENTARY,
        MediaType.VIDEO -> true
        else -> false
    }
}

/**
 * Shared discovery category-to-stored-subtype mapping used across discovery chips,
 * search repositories, and smart collection filters.
 */
object MediaTypeCategory {
    const val ALL = "ALL"
    const val BOOK = "BOOK"
    const val AUDIOBOOK = "AUDIOBOOK"
    const val MUSIC = "MUSIC"
    const val VIDEO = "VIDEO"
    const val PODCAST = "PODCAST"
    const val COMIC = "COMIC"
    const val DOCUMENT = "DOCUMENT"
    const val WEB_FICTION = "WEB_FICTION"
    const val TAGS = "TAGS"

    val discoveryCategories: List<Pair<String, String>> = listOf(
        ALL to "All",
        BOOK to "Books",
        AUDIOBOOK to "Audiobooks",
        MUSIC to "Music",
        VIDEO to "Videos",
        PODCAST to "Podcasts",
        COMIC to "Comics",
        DOCUMENT to "Documents",
        WEB_FICTION to "Web Fiction",
        TAGS to "Tags Only"
    )

    val categoryToStoredSubtypes: Map<String, List<String>> = mapOf(
        BOOK to listOf("BOOK", "EBOOK"),
        "EBOOK" to listOf("BOOK", "EBOOK"),
        AUDIOBOOK to listOf("AUDIOBOOK"),
        MUSIC to listOf("MUSIC", "MUSIC_TRACK", "MUSIC_ALBUM", "AUDIO", "MIDI", "MUSIC_SCORE"),
        "MUSIC_TRACK" to listOf("MUSIC", "MUSIC_TRACK", "MUSIC_ALBUM", "AUDIO", "MIDI", "MUSIC_SCORE"),
        "MUSIC_ALBUM" to listOf("MUSIC", "MUSIC_TRACK", "MUSIC_ALBUM", "AUDIO", "MIDI", "MUSIC_SCORE"),
        VIDEO to listOf("MOVIE", "TV_SHOW", "TV_EPISODE", "DOCUMENTARY", "VIDEO"),
        "VIDEOS" to listOf("MOVIE", "TV_SHOW", "TV_EPISODE", "DOCUMENTARY", "VIDEO"),
        "MOVIE" to listOf("MOVIE", "TV_SHOW", "TV_EPISODE", "DOCUMENTARY", "VIDEO"),
        "TV_SHOW" to listOf("TV_SHOW", "TV_EPISODE"),
        PODCAST to listOf("PODCAST", "PODCAST_EPISODE", "PODCAST_SERIES"),
        "PODCAST_EPISODE" to listOf("PODCAST", "PODCAST_EPISODE", "PODCAST_SERIES"),
        "PODCAST_SERIES" to listOf("PODCAST", "PODCAST_EPISODE", "PODCAST_SERIES"),
        COMIC to listOf("COMIC", "MANGA"),
        "MANGA" to listOf("COMIC", "MANGA"),
        DOCUMENT to listOf(
            "DOCUMENT",
            "MAGAZINE",
            "NEWSPAPER",
            "JOURNAL",
            "NEWS_ARTICLE",
            "REPORT",
            "PRESENTATION",
            "ACADEMIC_PAPER"
        )
    )

    fun expandMediaTypes(types: List<String>): List<String> {
        if (types.isEmpty()) return emptyList()
        return types.flatMap { raw ->
            val normalized = raw.trim().uppercase()
            categoryToStoredSubtypes[normalized] ?: listOf(normalized)
        }.distinct()
    }

    fun expandCategory(category: String): List<String> {
        val normalized = category.trim().uppercase()
        if (normalized.isBlank() || normalized == ALL) return emptyList()
        return categoryToStoredSubtypes[normalized] ?: listOf(normalized)
    }

    fun normalizeDiscoveryCategory(rawType: String?): String {
        val normalized = rawType?.trim()?.uppercase().orEmpty()
        return when (normalized) {
            "", ALL -> ALL
            BOOK, "EBOOK" -> BOOK
            AUDIOBOOK -> AUDIOBOOK
            MUSIC, "MUSIC_TRACK", "MUSIC_ALBUM", "AUDIO" -> MUSIC
            VIDEO, "VIDEOS", "MOVIE", "TV_SHOW", "TV_EPISODE", "DOCUMENTARY" -> VIDEO
            PODCAST, "PODCAST_EPISODE", "PODCAST_SERIES" -> PODCAST
            COMIC, "MANGA" -> COMIC
            DOCUMENT, "MAGAZINE", "NEWSPAPER", "JOURNAL", "NEWS_ARTICLE",
            "REPORT", "PRESENTATION", "ACADEMIC_PAPER" -> DOCUMENT
            WEB_FICTION, "STORY" -> WEB_FICTION
            TAGS -> TAGS
            else -> normalized
        }
    }
}

// Extension functions for MediaType
fun MediaType.getDisplayName(): String {
    return when (this) {
        MediaType.BOOK -> "Book"
        MediaType.EBOOK -> "E-Book"
        MediaType.AUDIOBOOK -> "Audiobook"
        MediaType.MOVIE -> "Movie"
        MediaType.TV_SHOW -> "TV Show"
        MediaType.DOCUMENTARY -> "Documentary"
        MediaType.MUSIC -> "Music"
        MediaType.MUSIC_TRACK -> "Music Track"
        MediaType.MUSIC_ALBUM -> "Music Album"
        MediaType.PODCAST -> "Podcast"
        MediaType.PODCAST_EPISODE -> "Podcast Episode"
        MediaType.PODCAST_SERIES -> "Podcast Series"
        MediaType.RADIO -> "Radio"
        MediaType.MIDI -> "MIDI"
        MediaType.MUSIC_SCORE -> "Music Score"
        MediaType.COMIC -> "Comic"
        MediaType.MANGA -> "Manga"
        MediaType.MAGAZINE -> "Magazine"
        MediaType.NEWSPAPER -> "Newspaper"
        MediaType.JOURNAL -> "Journal"
        MediaType.NEWS_ARTICLE -> "News Article"
        MediaType.DOCUMENT -> "Document"
        MediaType.REPORT -> "Report"
        MediaType.PRESENTATION -> "Presentation"
        MediaType.ACADEMIC_PAPER -> "Academic Paper"
        MediaType.WEB_FICTION -> "Web Fiction"
        MediaType.STORY -> "Story"
        MediaType.IMAGE -> "Image"
        MediaType.VIDEO -> "Video"
        MediaType.AUDIO -> "Audio"
        MediaType.UNKNOWN -> "Unknown"
    }
}

fun MediaType.getIcon(): String {
    return when (this) {
        MediaType.BOOK -> "📚"
        MediaType.EBOOK -> "📖"
        MediaType.AUDIOBOOK -> "🎧"
        MediaType.MOVIE -> "🎬"
        MediaType.TV_SHOW -> "📺"
        MediaType.DOCUMENTARY -> "🎥"
        MediaType.MUSIC -> "🎵"
        MediaType.MUSIC_TRACK -> "🎶"
        MediaType.MUSIC_ALBUM -> "💿"
        MediaType.PODCAST -> "🎙️"
        MediaType.PODCAST_EPISODE -> "🎧"
        MediaType.PODCAST_SERIES -> "📻"
        MediaType.RADIO -> "📻"
        MediaType.MIDI -> "🎹"
        MediaType.MUSIC_SCORE -> "🎼"
        MediaType.COMIC -> "💭"
        MediaType.MANGA -> "📔"
        MediaType.MAGAZINE -> "📰"
        MediaType.NEWSPAPER -> "📰"
        MediaType.JOURNAL -> "📓"
        MediaType.NEWS_ARTICLE -> "📄"
        MediaType.DOCUMENT -> "📄"
        MediaType.REPORT -> "📊"
        MediaType.PRESENTATION -> "📽️"
        MediaType.ACADEMIC_PAPER -> "📊"
        MediaType.WEB_FICTION -> "🌐"
        MediaType.STORY -> "📝"
        MediaType.IMAGE -> "🖼️"
        MediaType.VIDEO -> "🎞️"
        MediaType.AUDIO -> "🔊"
        MediaType.UNKNOWN -> "❓"
    }
}
