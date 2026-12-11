package com.universalmedialibrary.ui.reader

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmedialibrary.services.tts.TextToSpeechForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Enhanced Text-to-Speech System
 * Features:
 * - Android TTS integration via dedicated [TextToSpeechForegroundService]
 * - Voice selection (male/female, accents)
 * - Speed control (0.5x to 3.0x)
 * - Pitch control
 * - Synchronized text highlighting
 * - Sentence-by-sentence navigation
 * - Pause/Resume
 * - Skip forward/backward
 * - Lock screen MediaSessionCompat controls
 * - Sleep timer
 */

data class TtsSettings(
    val voice: String = "default",
    val speed: Float = 1.0f,           // 0.5 to 3.0
    val pitch: Float = 1.0f,           // 0.5 to 2.0
    val highlightSentences: Boolean = true,
    val autoScrollToSpeech: Boolean = true,
    val skipSilences: Boolean = true,
    val volume: Float = 1.0f           // 0.0 to 1.0
)

enum class TtsState {
    IDLE,
    INITIALIZING,
    PLAYING,
    PAUSED,
    ERROR
}

data class TtsPlaybackState(
    val state: TtsState = TtsState.IDLE,
    val currentSentenceIndex: Int = 0,
    val totalSentences: Int = 0,
    val progress: Float = 0f,
    val remainingTime: Long = 0L,      // in milliseconds
    val errorMessage: String? = null
)

/**
 * Text-to-Speech Controller bound to [TextToSpeechForegroundService] so playback
 * survives screen-off / background transitions while syncing sentence highlights
 * across reader composables.
 */
class TextToSpeechController(
    private val context: Context
) {
    private val appContext = context.applicationContext
    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var boundService: TextToSpeechForegroundService? = null
    private var isBound = false
    private var isBinding = false
    private var stateSyncJob: Job? = null

    private val _settings = MutableStateFlow(TtsSettings())
    val settings: StateFlow<TtsSettings> = _settings.asStateFlow()

    private val _playbackState = MutableStateFlow(TtsPlaybackState())
    val playbackState: StateFlow<TtsPlaybackState> = _playbackState.asStateFlow()

    private var pendingInitCallbacks = mutableListOf<(Boolean) -> Unit>()
    private var pendingText: String? = null
    private var pendingBookTitle: String = ""
    private var pendingPlay = false
    private var pendingVoice: String? = null

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val ttsBinder = service as? TextToSpeechForegroundService.TtsServiceBinder ?: return
            val ttsService = ttsBinder.getService()
            boundService = ttsService
            isBound = true
            isBinding = false
            attachToService(ttsService)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            stateSyncJob?.cancel()
            stateSyncJob = null
            boundService = null
            isBound = false
            isBinding = false
        }
    }

    fun initialize(onInitialized: (Boolean) -> Unit) {
        val service = boundService
        if (service != null) {
            service.initialize(onInitialized)
            return
        }

        pendingInitCallbacks.add(onInitialized)
        _playbackState.value = _playbackState.value.copy(state = TtsState.INITIALIZING)
        ensureServiceBound()
    }

    fun loadText(text: String, bookTitle: String = "") {
        val service = boundService
        if (service != null) {
            service.loadText(text, bookTitle)
        } else {
            pendingText = text
            pendingBookTitle = bookTitle
            val sentences = TextToSpeechForegroundService.splitIntoSentences(text)
            _playbackState.value = _playbackState.value.copy(
                totalSentences = sentences.size,
                currentSentenceIndex = 0,
                progress = 0f
            )
            ensureServiceBound()
        }
    }

    fun play() {
        TextToSpeechForegroundService.startForegroundNarration(appContext)
        val service = boundService
        if (service != null) {
            service.play()
        } else {
            pendingPlay = true
            ensureServiceBound()
        }
    }

    fun pause() {
        pendingPlay = false
        boundService?.pause()
    }

    fun resume() {
        TextToSpeechForegroundService.startForegroundNarration(appContext)
        val service = boundService
        if (service != null) {
            service.resume()
        } else {
            pendingPlay = true
            ensureServiceBound()
        }
    }

    fun stop() {
        pendingPlay = false
        boundService?.stopPlayback()
            ?: run {
                _playbackState.value = _playbackState.value.copy(
                    state = TtsState.IDLE,
                    currentSentenceIndex = 0,
                    progress = 0f
                )
            }
    }

    fun skipForward() {
        boundService?.skipForward()
    }

    fun skipBackward() {
        boundService?.skipBackward()
    }

    fun seekTo(sentenceIndex: Int) {
        boundService?.seekTo(sentenceIndex)
    }

    fun updateSettings(newSettings: TtsSettings) {
        _settings.value = newSettings
        boundService?.updateSettings(newSettings)
    }

    fun getAvailableVoices(): List<String> {
        return boundService?.getAvailableVoices() ?: emptyList()
    }

    fun setVoice(voiceName: String) {
        val service = boundService
        if (service != null) {
            service.setVoice(voiceName)
        } else {
            pendingVoice = voiceName
            _settings.value = _settings.value.copy(voice = voiceName)
        }
    }

    fun release() {
        stateSyncJob?.cancel()
        stateSyncJob = null
        if (isBound) {
            runCatching { appContext.unbindService(serviceConnection) }
            isBound = false
        }
        isBinding = false
        boundService = null
        pendingInitCallbacks.clear()
        controllerScope.cancel()
    }

    private fun ensureServiceBound() {
        if (isBound || isBinding) {
            return
        }
        isBinding = true
        val bindIntent = TextToSpeechForegroundService.createBindIntent(appContext)
        val bound = appContext.bindService(bindIntent, serviceConnection, Context.BIND_AUTO_CREATE)
        if (!bound) {
            isBinding = false
            _playbackState.value = _playbackState.value.copy(
                state = TtsState.ERROR,
                errorMessage = "Failed to bind TextToSpeechForegroundService"
            )
            val callbacks = pendingInitCallbacks.toList()
            pendingInitCallbacks.clear()
            callbacks.forEach { it(false) }
        }
    }

    private fun attachToService(service: TextToSpeechForegroundService) {
        stateSyncJob?.cancel()
        stateSyncJob = controllerScope.launch {
            launch {
                service.playbackState.collect { state ->
                    _playbackState.value = state
                }
            }
            launch {
                service.settings.collect { serviceSettings ->
                    _settings.value = serviceSettings
                }
            }
        }

        service.updateSettings(_settings.value)
        pendingText?.let { text ->
            service.loadText(text, pendingBookTitle)
            pendingText = null
        }
        pendingVoice?.let { voice ->
            service.setVoice(voice)
            pendingVoice = null
        }

        val callbacks = pendingInitCallbacks.toList()
        pendingInitCallbacks.clear()
        if (callbacks.isNotEmpty()) {
            service.initialize { success ->
                callbacks.forEach { it(success) }
            }
        }

        if (pendingPlay) {
            pendingPlay = false
            service.play()
        }
    }
}

/**
 * Text-to-Speech Control Panel
 */
@Composable
fun TextToSpeechControlPanel(
    controller: TextToSpeechController,
    modifier: Modifier = Modifier
) {
    val settings by controller.settings.collectAsStateWithLifecycle()
    val playbackState by controller.playbackState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showSettings by remember { mutableStateOf(false) }
    var sleepTimerMinutes by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        if (playbackState.state == TtsState.IDLE) {
            controller.initialize { success ->
                // Handle initialization result
            }
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (playbackState.state == TtsState.PLAYING) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = when (playbackState.state) {
                            TtsState.PLAYING -> Icons.Default.RecordVoiceOver
                            TtsState.PAUSED -> Icons.Default.Pause
                            TtsState.ERROR -> Icons.Default.Error
                            else -> Icons.AutoMirrored.Filled.VolumeUp
                        },
                        contentDescription = "Media image",
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Text-to-Speech",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                IconButton(onClick = { showSettings = !showSettings }) {
                    Icon(
                        if (showSettings) Icons.Default.ExpandLess else Icons.Default.Settings,
                        contentDescription = "Settings"
                    )
                }
            }

            // Progress
            if (playbackState.totalSentences > 0) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = playbackState.progress,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Sentence ${playbackState.currentSentenceIndex + 1} / ${playbackState.totalSentences}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (sleepTimerMinutes > 0) {
                            Text(
                                text = "Sleep: ${sleepTimerMinutes}min",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            }

            // Playback controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Skip backward
                IconButton(
                    onClick = { controller.skipBackward() },
                    enabled = playbackState.currentSentenceIndex > 0
                ) {
                    Icon(Icons.Default.SkipPrevious, "Previous")
                }

                // Rewind 10s
                IconButton(
                    onClick = { /* Implement rewind */ }
                ) {
                    Icon(Icons.Default.Replay10, "Rewind 10s")
                }

                // Play/Pause
                FloatingActionButton(
                    onClick = {
                        when (playbackState.state) {
                            TtsState.IDLE -> controller.play()
                            TtsState.PLAYING -> controller.pause()
                            TtsState.PAUSED -> controller.resume()
                            else -> {}
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.primary
                ) {
                    Icon(
                        imageVector = when (playbackState.state) {
                            TtsState.PLAYING -> Icons.Default.Pause
                            else -> Icons.Default.PlayArrow
                        },
                        contentDescription = "Play/Pause",
                        modifier = Modifier.size(32.dp)
                    )
                }

                // Forward 10s
                IconButton(
                    onClick = { /* Implement forward */ }
                ) {
                    Icon(Icons.Default.Forward10, "Forward 10s")
                }

                // Skip forward
                IconButton(
                    onClick = { controller.skipForward() },
                    enabled = playbackState.currentSentenceIndex < playbackState.totalSentences - 1
                ) {
                    Icon(Icons.Default.SkipNext, "Next")
                }
            }

            // Speed control
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Speed, null, modifier = Modifier.size(20.dp))
                Text(
                    text = "${String.format(Locale.US, "%.1f", settings.speed)}x",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.width(50.dp)
                )
                Slider(
                    value = settings.speed,
                    onValueChange = { speed ->
                        controller.updateSettings(settings.copy(speed = speed))
                    },
                    valueRange = 0.5f..3.0f,
                    steps = 24,
                    modifier = Modifier.weight(1f)
                )
            }

            // Settings panel
            if (showSettings) {
                HorizontalDivider()
                TtsSettingsPanel(
                    settings = settings,
                    controller = controller,
                    onSettingsChange = { controller.updateSettings(it) },
                    sleepTimer = sleepTimerMinutes,
                    onSleepTimerChange = { sleepTimerMinutes = it }
                )
            }
        }
    }
}

@Composable
private fun TtsSettingsPanel(
    settings: TtsSettings,
    controller: TextToSpeechController,
    onSettingsChange: (TtsSettings) -> Unit,
    sleepTimer: Int,
    onSleepTimerChange: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Pitch control
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Default.GraphicEq, null, modifier = Modifier.size(20.dp))
            Text(
                text = "Pitch: ${String.format(Locale.US, "%.1f", settings.pitch)}",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.width(80.dp)
            )
            Slider(
                value = settings.pitch,
                onValueChange = { onSettingsChange(settings.copy(pitch = it)) },
                valueRange = 0.5f..2.0f,
                steps = 14,
                modifier = Modifier.weight(1f)
            )
        }

        // Voice selection
val availableVoices = controller.getAvailableVoices()
        if (availableVoices.isNotEmpty()) {
            Text(
                text = "Voice",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            // Show first few voices as chips
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                availableVoices.take(3).forEach { voice ->
                    FilterChip(
                        selected = settings.voice == voice,
                        onClick = { controller.setVoice(voice) },
                        label = {
                            Text(
                                voice.take(15),
                                style = MaterialTheme.typography.bodySmall
                            )
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Highlight sentences
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Highlight Sentences", style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = settings.highlightSentences,
                onCheckedChange = { onSettingsChange(settings.copy(highlightSentences = it)) }
            )
        }

        // Auto-scroll
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Auto-Scroll", style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = settings.autoScrollToSpeech,
                onCheckedChange = { onSettingsChange(settings.copy(autoScrollToSpeech = it)) }
            )
        }

        // Sleep timer
        Text(
            text = "Sleep Timer",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(0, 15, 30, 60).forEach { minutes ->
                FilterChip(
                    selected = sleepTimer == minutes,
                    onClick = { onSleepTimerChange(minutes) },
                    label = {
                        Text(
                            if (minutes == 0) "Off" else "${minutes}min",
                            style = MaterialTheme.typography.bodySmall
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
