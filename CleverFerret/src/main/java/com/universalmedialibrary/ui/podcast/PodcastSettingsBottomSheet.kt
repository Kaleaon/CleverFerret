@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.podcast

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.universalmedialibrary.services.podcast.PodcastShowSettings
import java.util.Locale
import kotlin.math.roundToInt

private const val SPEED_STEP_TENTHS = 10f
private const val SPEED_SLIDER_STEPS = 24
private val SHEET_HORIZONTAL_PADDING = 20.dp
private val SHEET_BOTTOM_PADDING = 24.dp
private val SECTION_SPACING = 12.dp
private val ROW_SPACING = 12.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastSettingsBottomSheet(
    podcastTitle: String,
    initialSettings: PodcastShowSettings,
    externalError: String?,
    onDismiss: () -> Unit,
    onSave: (PodcastShowSettings) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        PodcastSettingsSheetContent(
            podcastTitle = podcastTitle,
            initialSettings = initialSettings,
            externalError = externalError,
            onDismiss = onDismiss,
            onSave = onSave
        )
    }
}

@Composable
private fun PodcastSettingsSheetContent(
    podcastTitle: String,
    initialSettings: PodcastShowSettings,
    externalError: String?,
    onDismiss: () -> Unit,
    onSave: (PodcastShowSettings) -> Unit
) {
    var form by remember(initialSettings) {
        mutableStateOf(PodcastSettingsFormState.fromSettings(initialSettings))
    }
    val candidate = form.toCandidate()
    val errorText = candidate.errorMessage ?: externalError

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = SHEET_HORIZONTAL_PADDING)
            .padding(bottom = SHEET_BOTTOM_PADDING),
        verticalArrangement = Arrangement.spacedBy(SECTION_SPACING)
    ) {
        Text(
            text = "Show Settings",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = podcastTitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        HorizontalDivider()
        PlaybackPreferencesSection(form = form, onFormChange = { form = it })
        HorizontalDivider()
        RetentionPreferencesSection(form = form, onFormChange = { form = it })
        if (!errorText.isNullOrBlank()) {
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        SheetActionRow(
            saveEnabled = candidate.settings != null,
            onDismiss = onDismiss,
            onSave = { candidate.settings?.let(onSave) }
        )
    }
}

@Composable
private fun PlaybackPreferencesSection(
    form: PodcastSettingsFormState,
    onFormChange: (PodcastSettingsFormState) -> Unit
) {
    val speedLabel = String.format(Locale.US, "%.1fx", form.playbackSpeed)
    Text(
        text = "Playback",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = "Playback speed", style = MaterialTheme.typography.bodyMedium)
        Text(
            text = speedLabel,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
    Slider(
        value = form.playbackSpeed,
        onValueChange = { onFormChange(form.copy(playbackSpeed = roundSpeedToTenth(it))) },
        valueRange = PodcastShowSettings.MIN_PLAYBACK_SPEED..PodcastShowSettings.MAX_PLAYBACK_SPEED,
        steps = SPEED_SLIDER_STEPS,
        modifier = Modifier.fillMaxWidth()
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ROW_SPACING)
    ) {
        OutlinedTextField(
            value = form.skipIntroText,
            onValueChange = { onFormChange(form.copy(skipIntroText = it)) },
            label = { Text("Skip intro (sec)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
            value = form.skipOutroText,
            onValueChange = { onFormChange(form.copy(skipOutroText = it)) },
            label = { Text("Skip outro (sec)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun RetentionPreferencesSection(
    form: PodcastSettingsFormState,
    onFormChange: (PodcastSettingsFormState) -> Unit
) {
    Text(
        text = "Downloads & Retention",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold
    )
    SettingsToggleRow(
        label = "Auto-download new episodes",
        checked = form.autoDownload,
        onCheckedChange = { onFormChange(form.copy(autoDownload = it)) }
    )
    SettingsToggleRow(
        label = "Download on Wi-Fi only",
        checked = form.downloadWifiOnly,
        onCheckedChange = { onFormChange(form.copy(downloadWifiOnly = it)) }
    )
    SettingsToggleRow(
        label = "Auto-delete played episodes",
        checked = form.autoDelete,
        onCheckedChange = { onFormChange(form.copy(autoDelete = it)) }
    )
    SettingsToggleRow(
        label = "Keep all episodes",
        checked = form.keepAllEpisodes,
        onCheckedChange = { onFormChange(form.copy(keepAllEpisodes = it)) }
    )
    if (!form.keepAllEpisodes) {
        OutlinedTextField(
            value = form.keepEpisodesText,
            onValueChange = { onFormChange(form.copy(keepEpisodesText = it)) },
            label = { Text("Episodes to keep") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun SettingsToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SheetActionRow(
    saveEnabled: Boolean,
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    Spacer(modifier = Modifier.height(SECTION_SPACING))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = onDismiss) {
            Text("Cancel")
        }
        Button(
            onClick = onSave,
            enabled = saveEnabled
        ) {
            Text("Save")
        }
    }
}

private data class SettingsCandidate(
    val settings: PodcastShowSettings?,
    val errorMessage: String?
)

private data class PodcastSettingsFormState(
    val playbackSpeed: Float,
    val skipIntroText: String,
    val skipOutroText: String,
    val autoDownload: Boolean,
    val downloadWifiOnly: Boolean,
    val autoDelete: Boolean,
    val keepAllEpisodes: Boolean,
    val keepEpisodesText: String
) {
    fun toCandidate(): SettingsCandidate {
        val skipIntro = skipIntroText.trim().toIntOrNull()
        val skipOutro = skipOutroText.trim().toIntOrNull()
        val keepEpisodes = if (keepAllEpisodes) {
            PodcastShowSettings.KEEP_ALL_EPISODES
        } else {
            keepEpisodesText.trim().toIntOrNull()
        }
        return when {
            skipIntro == null -> SettingsCandidate(null, "Enter a valid number of seconds for intro skip")
            skipOutro == null -> SettingsCandidate(null, "Enter a valid number of seconds for outro skip")
            keepEpisodes == null -> SettingsCandidate(null, "Enter a valid positive number of episodes to keep")
            else -> {
                val candidate = PodcastShowSettings(
                    playbackSpeed = playbackSpeed,
                    skipIntro = skipIntro,
                    skipOutro = skipOutro,
                    autoDownload = autoDownload,
                    downloadWifiOnly = downloadWifiOnly,
                    keepEpisodes = keepEpisodes,
                    autoDelete = autoDelete
                )
                val validationError = candidate.validationError()
                if (validationError != null) {
                    SettingsCandidate(null, validationError)
                } else {
                    SettingsCandidate(candidate, null)
                }
            }
        }
    }

    companion object {
        fun fromSettings(settings: PodcastShowSettings): PodcastSettingsFormState {
            val isKeepAll = settings.keepEpisodes == PodcastShowSettings.KEEP_ALL_EPISODES
            val initialKeepCount = if (isKeepAll) {
                PodcastShowSettings.DEFAULT_KEEP_EPISODES
            } else {
                settings.keepEpisodes
            }
            return PodcastSettingsFormState(
                playbackSpeed = PodcastShowSettings.normalizePlaybackSpeed(settings.playbackSpeed),
                skipIntroText = settings.skipIntro.toString(),
                skipOutroText = settings.skipOutro.toString(),
                autoDownload = settings.autoDownload,
                downloadWifiOnly = settings.downloadWifiOnly,
                autoDelete = settings.autoDelete,
                keepAllEpisodes = isKeepAll,
                keepEpisodesText = initialKeepCount.toString()
            )
        }
    }
}

private fun roundSpeedToTenth(value: Float): Float =
    (value * SPEED_STEP_TENTHS).roundToInt() / SPEED_STEP_TENTHS
