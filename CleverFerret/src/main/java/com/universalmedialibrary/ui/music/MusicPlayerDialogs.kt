package com.universalmedialibrary.ui.music

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.universalmedialibrary.data.preferences.AudioPlaybackPreferences
import com.universalmedialibrary.services.media.SleepTimerState
import com.universalmedialibrary.ui.media.theme.MediaSpacing
import java.util.Locale

private const val QUICK_EXTEND_MINUTES = 10
private const val MINUTES_PER_HOUR = 60
private const val SECONDS_PER_MINUTE = 60L
private val SLEEP_TIMER_PRESET_MINUTES = listOf(5, 10, 15, 30, 45, 60, 90, 120)
private val SHAKE_EXTEND_OPTIONS_MINUTES = listOf(5, 10, 15, 30)

/**
 * Configuration and callbacks for shake-to-extend settings in [SleepTimerDialog].
 */
data class ShakeToExtendConfig(
    val enabled: Boolean = AudioPlaybackPreferences.DEFAULT_SHAKE_TO_EXTEND_ENABLED,
    val extendMinutes: Int = AudioPlaybackPreferences.DEFAULT_SHAKE_EXTEND_MINUTES,
    val isSensorAvailable: Boolean = true,
    val onEnabledChange: (Boolean) -> Unit = {},
    val onExtendMinutesChange: (Int) -> Unit = {}
)

/**
 * Playback speed control dialog
 */
@Composable
fun PlaybackSpeedDialog(
    currentSpeed: Float,
    onSpeedSelected: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
    
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Playback Speed") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                speeds.forEach { speed ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = currentSpeed == speed,
                                onClick = {
                                    onSpeedSelected(speed)
                                    onDismiss()
                                }
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = currentSpeed == speed,
                            onClick = null
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${speed}x",
                            style = MaterialTheme.typography.bodyLarge
                        )
                        if (speed == 1.0f) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "(Normal)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

/**
 * Equalizer dialog with presets
 */
@Composable
fun EqualizerDialog(
    currentPreset: String,
    onPresetSelected: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val presets = listOf(
        "Normal" to "Flat response",
        "Pop" to "Emphasis on vocals",
        "Rock" to "Enhanced bass and treble",
        "Jazz" to "Smooth mids and highs",
        "Classical" to "Natural acoustic",
        "Hip Hop" to "Heavy bass",
        "Electronic" to "Punchy bass and highs",
        "Acoustic" to "Warm natural sound"
    )
    
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Equalizer Preset") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                presets.forEach { (name, description) ->
                    ListItem(
                        headlineContent = { Text(name) },
                        supportingContent = { Text(description, style = MaterialTheme.typography.bodySmall) },
                        leadingContent = {
                            RadioButton(
                                selected = currentPreset == name,
                                onClick = { 
                                    onPresetSelected(name)
                                    onDismiss()
                                }
                            )
                        },
                        modifier = Modifier.clickable {
                            onPresetSelected(name)
                            onDismiss()
                        }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

/**
 * Volume control dialog
 */
@Composable
fun VolumeDialog(
    currentVolume: Float,
    onVolumeChange: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Volume Control") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Icon(
                    if (currentVolume > 0.5f) Icons.AutoMirrored.Filled.VolumeUp 
                    else if (currentVolume > 0f) Icons.Default.VolumeDown
                    else Icons.Default.VolumeOff,
                    contentDescription = "Media image",
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                
                Text(
                    text = "${(currentVolume * 100).toInt()}%",
                    style = MaterialTheme.typography.headlineMedium
                )
                
                Slider(
                    value = currentVolume,
                    onValueChange = onVolumeChange,
                    modifier = Modifier.fillMaxWidth()
                )
                
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = { onVolumeChange(0f) }) {
                        Text("Mute")
                    }
                    TextButton(onClick = { onVolumeChange(1f) }) {
                        Text("Max")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}

/**
 * Sleep timer dialog with active timer controls, preset durations, and shake-to-extend settings
 */
@Suppress("FunctionNaming", "LongParameterList")
@Composable
fun SleepTimerDialog(
    onTimerSet: (minutes: Int) -> Unit,
    onDismiss: () -> Unit,
    sleepTimerState: SleepTimerState = SleepTimerState(),
    onAddTime: (Int) -> Unit = {},
    onCancelTimer: () -> Unit = {},
    shakeConfig: ShakeToExtendConfig? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sleep Timer") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MediaSpacing.MD)
            ) {
                if (sleepTimerState.isActive) {
                    ActiveSleepTimerSection(
                        sleepTimerState = sleepTimerState,
                        onAddTime = onAddTime,
                        onCancelTimer = {
                            onCancelTimer()
                            onDismiss()
                        }
                    )
                    HorizontalDivider()
                }

                if (shakeConfig != null) {
                    ShakeToExtendSection(config = shakeConfig)
                    HorizontalDivider()
                }

                SleepTimerPresetList(
                    onTimerSet = { minutes ->
                        onTimerSet(minutes)
                        onDismiss()
                    }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Suppress("FunctionNaming")
@Composable
private fun ActiveSleepTimerSection(
    sleepTimerState: SleepTimerState,
    onAddTime: (Int) -> Unit,
    onCancelTimer: () -> Unit
) {
    val countdownText = formatSleepTimerCountdown(sleepTimerState.remainingSeconds)
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MediaSpacing.MD),
            verticalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
        ) {
            Text(
                text = "Time remaining",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Text(
                text = countdownText,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
            ) {
                FilledTonalButton(
                    onClick = { onAddTime(QUICK_EXTEND_MINUTES) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("+$QUICK_EXTEND_MINUTES min")
                }
                OutlinedButton(
                    onClick = onCancelTimer,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel")
                }
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ShakeToExtendSection(
    config: ShakeToExtendConfig
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MediaSpacing.SM)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Shake to extend",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = if (config.isSensorAvailable) {
                        "Shake device to add time while timer is running"
                    } else {
                        "Accelerometer unavailable on this device"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = config.enabled && config.isSensorAvailable,
                onCheckedChange = config.onEnabledChange,
                enabled = config.isSensorAvailable
            )
        }

        if (config.enabled && config.isSensorAvailable) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MediaSpacing.XS)
            ) {
                SHAKE_EXTEND_OPTIONS_MINUTES.forEach { minutes ->
                    FilterChip(
                        selected = config.extendMinutes == minutes,
                        onClick = { config.onExtendMinutesChange(minutes) },
                        label = { Text("+${minutes}m") }
                    )
                }
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SleepTimerPresetList(
    onTimerSet: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Stop playback after:",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SLEEP_TIMER_PRESET_MINUTES.forEach { minutes ->
            OutlinedButton(
                onClick = { onTimerSet(minutes) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (minutes >= MINUTES_PER_HOUR) {
                        val hours = minutes / MINUTES_PER_HOUR
                        val remainder = minutes % MINUTES_PER_HOUR
                        if (remainder > 0) {
                            "${hours}h ${remainder}m"
                        } else {
                            "$hours hour${if (hours > 1) "s" else ""}"
                        }
                    } else {
                        "$minutes minutes"
                    }
                )
            }
        }
    }
}

private fun formatSleepTimerCountdown(remainingSeconds: Long): String {
    val safeSeconds = remainingSeconds.coerceAtLeast(0L)
    val minutes = safeSeconds / SECONDS_PER_MINUTE
    val seconds = safeSeconds % SECONDS_PER_MINUTE
    return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
}

/**
 * Add to playlist dialog
 */
@Composable
fun AddToPlaylistDialog(
    playlists: List<String>,
    onPlaylistSelected: (String) -> Unit,
    onCreateNew: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to Playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        onCreateNew()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add")
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Create New Playlist")
                }
                
                if (playlists.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    
                    playlists.forEach { playlist ->
                        ListItem(
                            headlineContent = { Text(playlist) },
                            leadingContent = {
                                Icon(Icons.Default.PlaylistPlay, contentDescription = "Play playlist")
                            },
                            modifier = Modifier.clickable {
                                onPlaylistSelected(playlist)
                                onDismiss()
                            }
                        )
                    }
                } else {
                    Text(
                        "No playlists yet. Create one!",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
