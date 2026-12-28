package com.universalmedialibrary.ui.modern.stats

// Reading-stats UI state types, extracted from ModernReadingStatsScreen.kt
// when the unreachable ui.modern screens were removed; still used by
// ReadingStatisticsViewModel.toModernReadingStatsUiState().

data class StatsKpi(val label: String, val value: String)

data class StatsBucket(val label: String, val value: Float)

data class StatsBreakdown(val label: String, val value: Int, val pct: Float) // pct 0..1

data class TopAuthor(val name: String, val count: Int)

data class ModernReadingStatsUiState(
    val kpis: List<StatsKpi>,
    val activity: List<StatsBucket>,
    val breakdown: List<StatsBreakdown>,
    val topAuthors: List<TopAuthor>,
    val streakDays: Int,
)
