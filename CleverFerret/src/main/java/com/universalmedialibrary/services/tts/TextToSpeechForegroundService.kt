package com.universalmedialibrary.services.tts

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media.session.MediaButtonReceiver
import com.universalmedialibrary.R
import com.universalmedialibrary.ui.reader.TtsPlaybackState
import com.universalmedialibrary.ui.reader.TtsSettings
import com.universalmedialibrary.ui.reader.TtsState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Dedicated Android Foreground Service for background Text-to-Speech narration.
 *
 * Manages:
 * - Android [TextToSpeech] engine lifecycle independent of UI composables
 * - [MediaSessionCompat] with transport callbacks for lock screen & hardware buttons
 * - Ongoing [NotificationCompat.MediaStyle] notification with 25-word sentence truncation
 * - Music-stream [AudioFocusRequest] handling and noisy-audio disconnect handling
 * - Partial [PowerManager.WakeLock] held strictly during active speech synthesis
 */
class TextToSpeechForegroundService : Service() {

    private val binder = TtsServiceBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var notificationHelper: TtsNotificationHelper

    private val _settings = MutableStateFlow(TtsSettings())
    val settings: StateFlow<TtsSettings> = _settings.asStateFlow()

    private val _playbackState = MutableStateFlow(TtsPlaybackState())
    val playbackState: StateFlow<TtsPlaybackState> = _playbackState.asStateFlow()

    private var tts: TextToSpeech? = null
    private var isTtsInitialized = false
    private var isTtsInitializing = false
    private var pendingInitCallbacks = mutableListOf<(Boolean) -> Unit>()
    private var playWhenInitialized = false

    private var mediaSession: MediaSessionCompat? = null
    internal var lastMediaMetadata: MediaMetadataCompat? = null
        private set
    internal var lastPlaybackStateCompat: PlaybackStateCompat? = null
        private set
    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus = false
    private var resumeOnFocusGain = false

    private var wakeLock: PowerManager.WakeLock? = null
    private var isForegroundActive = false
    private var noisyReceiverRegistered = false

    private var bookTitle: String = ""
    private var sentences: List<String> = emptyList()
    private var currentSentenceIndex: Int = 0

    internal var ttsFactory: (Context, TextToSpeech.OnInitListener) -> TextToSpeech =
        { ctx, listener -> TextToSpeech(ctx, listener) }

    inner class TtsServiceBinder : Binder() {
        fun getService(): TextToSpeechForegroundService = this@TextToSpeechForegroundService
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        mainHandler.post { handleAudioFocusChange(focusChange) }
    }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY &&
                _playbackState.value.state == TtsState.PLAYING
            ) {
                pause()
            }
        }
    }

    private val mediaSessionCallback = object : MediaSessionCompat.Callback() {
        override fun onPlay() {
            play()
        }

        override fun onPause() {
            pause()
        }

        override fun onSkipToNext() {
            skipForward()
        }

        override fun onSkipToPrevious() {
            skipBackward()
        }

        override fun onStop() {
            stopPlayback()
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        notificationHelper = TtsNotificationHelper(this)
        notificationHelper.ensureNotificationChannel()
        initializeMediaSession()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null && Intent.ACTION_MEDIA_BUTTON == intent.action) {
            MediaButtonReceiver.handleIntent(mediaSession, intent)
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_START_NARRATION -> promoteToForeground()
            ACTION_PLAY -> play()
            ACTION_PAUSE -> pause()
            ACTION_SKIP_NEXT -> skipForward()
            ACTION_SKIP_PREVIOUS -> skipBackward()
            ACTION_STOP -> stopPlayback()
        }

        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        releaseWakeLock()
        abandonAudioFocus()
        unregisterNoisyReceiver()
        releaseTtsEngine()
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    fun initialize(onInitialized: (Boolean) -> Unit) {
        if (isTtsInitialized && tts != null) {
            onInitialized(true)
            return
        }

        pendingInitCallbacks.add(onInitialized)
        if (isTtsInitializing) {
            return
        }

        isTtsInitializing = true
        _playbackState.value = _playbackState.value.copy(state = TtsState.INITIALIZING, errorMessage = null)

        tts = ttsFactory(applicationContext) { status ->
            mainHandler.post { handleTtsInitResult(status) }
        }
    }

    fun loadText(text: String, title: String = "") {
        if (_playbackState.value.state == TtsState.PLAYING) {
            tts?.stop()
            releaseWakeLock()
            abandonAudioFocus()
            unregisterNoisyReceiver()
        }

        if (title.isNotBlank()) {
            bookTitle = title.trim()
        }
        sentences = splitIntoSentences(text)
        currentSentenceIndex = 0

        _playbackState.value = _playbackState.value.copy(
            state = if (_playbackState.value.state == TtsState.PLAYING) TtsState.IDLE else _playbackState.value.state,
            totalSentences = sentences.size,
            currentSentenceIndex = 0,
            progress = 0f,
            errorMessage = null
        )
        updateMediaMetadata()
    }

    fun play() {
        if (sentences.isEmpty()) {
            return
        }

        if (!isTtsInitialized || tts == null) {
            playWhenInitialized = true
            initialize { }
            return
        }

        if (_playbackState.value.state == TtsState.PAUSED) {
            resume()
        } else {
            startSpeakingSentence(currentSentenceIndex)
        }
    }

    fun resume() {
        if (sentences.isEmpty()) {
            return
        }
        if (!isTtsInitialized || tts == null) {
            playWhenInitialized = true
            initialize { }
            return
        }
        startSpeakingSentence(currentSentenceIndex)
    }

    fun pause() {
        resumeOnFocusGain = false
        tts?.stop()
        releaseWakeLock()
        abandonAudioFocus()
        unregisterNoisyReceiver()

        _playbackState.value = _playbackState.value.copy(state = TtsState.PAUSED)
        updatePlaybackStateCompat(PlaybackStateCompat.STATE_PAUSED)
        updateNotificationForPausedState()
    }

    fun stopPlayback() {
        resumeOnFocusGain = false
        playWhenInitialized = false
        releaseWakeLock()
        abandonAudioFocus()
        unregisterNoisyReceiver()
        releaseTtsEngine()

        currentSentenceIndex = 0
        _playbackState.value = _playbackState.value.copy(
            state = TtsState.IDLE,
            currentSentenceIndex = 0,
            progress = 0f,
            errorMessage = null
        )

        mediaSession?.isActive = false
        updatePlaybackStateCompat(PlaybackStateCompat.STATE_STOPPED)
        stopForegroundNotification(removeNotification = true)
        stopSelf()
    }

    fun skipForward() {
        if (currentSentenceIndex < sentences.size - 1) {
            startSpeakingSentence(currentSentenceIndex + 1)
        }
    }

    fun skipBackward() {
        if (currentSentenceIndex > 0) {
            startSpeakingSentence(currentSentenceIndex - 1)
        }
    }

    fun seekTo(sentenceIndex: Int) {
        if (sentenceIndex in sentences.indices) {
            startSpeakingSentence(sentenceIndex)
        }
    }

    fun updateSettings(newSettings: TtsSettings) {
        _settings.value = newSettings
        tts?.setSpeechRate(newSettings.speed)
        tts?.setPitch(newSettings.pitch)
        if (_playbackState.value.state == TtsState.PLAYING) {
            updatePlaybackStateCompat(PlaybackStateCompat.STATE_PLAYING)
        }
    }

    fun getAvailableVoices(): List<String> {
        return runCatching {
            tts?.voices?.map { it.name }.orEmpty()
        }.getOrDefault(emptyList())
    }

    fun setVoice(voiceName: String) {
        runCatching {
            tts?.voices?.find { it.name == voiceName }?.let { voice ->
                tts?.voice = voice
                _settings.value = _settings.value.copy(voice = voiceName)
            }
        }
    }

    internal fun getMediaSession(): MediaSessionCompat? = mediaSession

    internal fun isWakeLockHeld(): Boolean = wakeLock?.isHeld == true

    internal fun isAudioFocusHeld(): Boolean = hasAudioFocus

    internal fun isTtsEngineActive(): Boolean = tts != null && isTtsInitialized

    internal fun buildNotification(): Notification {
        return notificationHelper.buildNotification(
            bookTitle = bookTitle,
            sentencePreview = buildNotificationSentenceText(),
            sentenceCounter = buildSentenceCounterText(),
            isPlaying = _playbackState.value.state == TtsState.PLAYING,
            sessionToken = mediaSession?.sessionToken
        )
    }

    private fun handleTtsInitResult(status: Int) {
        isTtsInitializing = false
        isTtsInitialized = status == TextToSpeech.SUCCESS

        if (isTtsInitialized) {
            setupTtsEngine()
            _playbackState.value = _playbackState.value.copy(
                state = TtsState.IDLE,
                errorMessage = null
            )
        } else {
            _playbackState.value = _playbackState.value.copy(
                state = TtsState.ERROR,
                errorMessage = "Failed to initialize TTS"
            )
        }

        val callbacks = pendingInitCallbacks.toList()
        pendingInitCallbacks.clear()
        callbacks.forEach { it(isTtsInitialized) }

        if (isTtsInitialized && playWhenInitialized) {
            playWhenInitialized = false
            startSpeakingSentence(currentSentenceIndex)
        }
    }

    private fun setupTtsEngine() {
        val engine = tts ?: return
        engine.setSpeechRate(_settings.value.speed)
        engine.setPitch(_settings.value.pitch)
        engine.language = Locale.getDefault()
        engine.setAudioAttributes(buildSpeechAudioAttributes())

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val index = utteranceId?.toIntOrNull() ?: currentSentenceIndex
                mainHandler.post { handleUtteranceStarted(index) }
            }

            override fun onDone(utteranceId: String?) {
                val index = utteranceId?.toIntOrNull() ?: currentSentenceIndex
                mainHandler.post { handleUtteranceCompleted(index) }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                mainHandler.post { handleUtteranceError() }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                mainHandler.post { handleUtteranceError() }
            }
        })
    }

    private fun startSpeakingSentence(index: Int) {
        if (index !in sentences.indices) {
            return
        }

        if (!requestAudioFocus()) {
            _playbackState.value = _playbackState.value.copy(
                state = TtsState.PAUSED,
                errorMessage = "Unable to acquire audio focus"
            )
            updatePlaybackStateCompat(PlaybackStateCompat.STATE_PAUSED)
            return
        }

        currentSentenceIndex = index
        acquireWakeLock()
        registerNoisyReceiver()
        mediaSession?.isActive = true

        _playbackState.value = _playbackState.value.copy(
            state = TtsState.PLAYING,
            currentSentenceIndex = index,
            totalSentences = sentences.size,
            progress = calculateProgress(index),
            errorMessage = null
        )

        updateMediaMetadata()
        updatePlaybackStateCompat(PlaybackStateCompat.STATE_PLAYING)
        promoteToForeground()

        val result = tts?.speak(
            sentences[index],
            TextToSpeech.QUEUE_FLUSH,
            null,
            index.toString()
        )
        if (result == TextToSpeech.ERROR) {
            handleUtteranceError()
        }
    }

    private fun handleUtteranceStarted(index: Int) {
        if (index !in sentences.indices) {
            return
        }
        currentSentenceIndex = index
        _playbackState.value = _playbackState.value.copy(
            state = TtsState.PLAYING,
            currentSentenceIndex = index,
            totalSentences = sentences.size,
            progress = calculateProgress(index),
            errorMessage = null
        )
        updateMediaMetadata()
        updatePlaybackStateCompat(PlaybackStateCompat.STATE_PLAYING)
        refreshNotification()
    }

    private fun handleUtteranceCompleted(index: Int) {
        if (_playbackState.value.state != TtsState.PLAYING) {
            return
        }

        if (index >= sentences.size - 1) {
            handlePlaybackFinished()
        } else {
            startSpeakingSentence(index + 1)
        }
    }

    private fun handlePlaybackFinished() {
        releaseWakeLock()
        abandonAudioFocus()
        unregisterNoisyReceiver()

        _playbackState.value = _playbackState.value.copy(
            state = TtsState.IDLE,
            progress = 1f
        )

        mediaSession?.isActive = false
        updatePlaybackStateCompat(PlaybackStateCompat.STATE_STOPPED)
        stopForegroundNotification(removeNotification = true)
        stopSelf()
    }

    private fun handleUtteranceError() {
        releaseWakeLock()
        abandonAudioFocus()
        unregisterNoisyReceiver()

        _playbackState.value = _playbackState.value.copy(
            state = TtsState.ERROR,
            errorMessage = "Playback error"
        )
        updatePlaybackStateCompat(PlaybackStateCompat.STATE_ERROR)
        stopForegroundNotification(removeNotification = true)
    }

    private fun handleAudioFocusChange(focusChange: Int) {
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                hasAudioFocus = false
                if (_playbackState.value.state == TtsState.PLAYING) {
                    pause()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (_playbackState.value.state == TtsState.PLAYING) {
                    pauseForTransientFocusLoss()
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                if (resumeOnFocusGain && _playbackState.value.state == TtsState.PAUSED) {
                    resumeOnFocusGain = false
                    resume()
                }
            }
        }
    }

    private fun pauseForTransientFocusLoss() {
        resumeOnFocusGain = true
        tts?.stop()
        releaseWakeLock()
        unregisterNoisyReceiver()
        _playbackState.value = _playbackState.value.copy(state = TtsState.PAUSED)
        updatePlaybackStateCompat(PlaybackStateCompat.STATE_PAUSED)
        updateNotificationForPausedState()
    }

    private fun initializeMediaSession() {
        mediaSession = MediaSessionCompat(this, MEDIA_SESSION_TAG).apply {
            setCallback(mediaSessionCallback)
            updatePlaybackStateCompat(PlaybackStateCompat.STATE_NONE)
        }
    }

    private fun updateMediaMetadata() {
        val displayTitle = bookTitle.ifBlank { getString(R.string.tts_notification_default_title) }
        val counterText = buildSentenceCounterText()
        val sentencePreview = buildNotificationSentenceText()

        val metadata = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, displayTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, counterText)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, sentencePreview)
            .build()
        lastMediaMetadata = metadata
        mediaSession?.setMetadata(metadata)
    }

    private fun updatePlaybackStateCompat(state: Int) {
        val speed = if (state == PlaybackStateCompat.STATE_PLAYING) _settings.value.speed else 0f
        val playbackStateCompat = PlaybackStateCompat.Builder()
            .setActions(SUPPORTED_MEDIA_ACTIONS)
            .setState(state, currentSentenceIndex.toLong(), speed)
            .build()
        lastPlaybackStateCompat = playbackStateCompat
        mediaSession?.setPlaybackState(playbackStateCompat)
    }

    private fun promoteToForeground() {
        val notification = buildNotification()
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
        isForegroundActive = true
    }

    private fun refreshNotification() {
        if (!isForegroundActive) {
            return
        }
        val notificationManager = getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            notificationManager.notify(NOTIFICATION_ID, buildNotification())
        }.onFailure { error ->
            Log.w(TAG, "Unable to update TTS notification", error)
        }
    }

    private fun updateNotificationForPausedState() {
        val notification = buildNotification()
        if (isForegroundActive) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
            isForegroundActive = false
        }
        val notificationManager = getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            notificationManager.notify(NOTIFICATION_ID, notification)
        }.onFailure { error ->
            Log.w(TAG, "Unable to post paused TTS notification", error)
        }
    }

    private fun stopForegroundNotification(removeNotification: Boolean) {
        val flag = if (removeNotification) {
            ServiceCompat.STOP_FOREGROUND_REMOVE
        } else {
            ServiceCompat.STOP_FOREGROUND_DETACH
        }
        ServiceCompat.stopForeground(this, flag)
        isForegroundActive = false
        if (removeNotification) {
            getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        }
    }

    private fun requestAudioFocus(): Boolean {
        if (hasAudioFocus) {
            return true
        }
        val manager = audioManager ?: return false
        val request = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(buildSpeechAudioAttributes())
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener(audioFocusChangeListener)
            .build()
            .also { audioFocusRequest = it }

        val granted = manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        hasAudioFocus = granted
        return granted
    }

    private fun abandonAudioFocus() {
        val request = audioFocusRequest
        if (request != null) {
            audioManager?.abandonAudioFocusRequest(request)
        }
        hasAudioFocus = false
    }

    private fun acquireWakeLock() {
        val lock = wakeLock ?: run {
            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
                wakeLock = this
            }
        }
        if (!lock.isHeld) {
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
        }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        if (lock.isHeld) {
            runCatching { lock.release() }
        }
    }

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) {
            return
        }
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        ContextCompat.registerReceiver(
            this,
            becomingNoisyReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        noisyReceiverRegistered = true
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) {
            return
        }
        runCatching { unregisterReceiver(becomingNoisyReceiver) }
        noisyReceiverRegistered = false
    }

    private fun releaseTtsEngine() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        isTtsInitialized = false
        isTtsInitializing = false
    }

    private fun buildSpeechAudioAttributes(): AudioAttributes {
        return AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .setLegacyStreamType(AudioManager.STREAM_MUSIC)
            .build()
    }

    private fun buildSentenceCounterText(): String {
        return if (sentences.isNotEmpty()) {
            "Sentence ${currentSentenceIndex + 1} / ${sentences.size}"
        } else {
            getString(R.string.tts_notification_default_title)
        }
    }

    private fun buildNotificationSentenceText(): String {
        val currentSentence = sentences.getOrNull(currentSentenceIndex).orEmpty()
        return if (currentSentence.isNotBlank()) {
            truncateToMaxWords(currentSentence, MAX_NOTIFICATION_WORDS)
        } else {
            buildSentenceCounterText()
        }
    }

    private fun calculateProgress(index: Int): Float {
        return if (sentences.isNotEmpty()) {
            index.toFloat() / sentences.size.toFloat()
        } else {
            0f
        }
    }

    companion object {
        private const val TAG = "TtsForegroundService"
        private const val MEDIA_SESSION_TAG = "CleverFerretTtsSession"
        private const val WAKE_LOCK_TAG = "CleverFerret:TtsPlaybackWakeLock"

        const val CHANNEL_ID = "tts_playback_channel"
        const val NOTIFICATION_ID = 2002
        const val MAX_NOTIFICATION_WORDS = 25

        const val ACTION_START_NARRATION = "com.universalmedialibrary.tts.ACTION_START_NARRATION"
        const val ACTION_PLAY = "com.universalmedialibrary.tts.ACTION_PLAY"
        const val ACTION_PAUSE = "com.universalmedialibrary.tts.ACTION_PAUSE"
        const val ACTION_SKIP_NEXT = "com.universalmedialibrary.tts.ACTION_SKIP_NEXT"
        const val ACTION_SKIP_PREVIOUS = "com.universalmedialibrary.tts.ACTION_SKIP_PREVIOUS"
        const val ACTION_STOP = "com.universalmedialibrary.tts.ACTION_STOP"

        private const val WAKE_LOCK_TIMEOUT_MS = 2L * 60L * 60L * 1000L

        private const val SUPPORTED_MEDIA_ACTIONS =
            PlaybackStateCompat.ACTION_PLAY or
                PlaybackStateCompat.ACTION_PAUSE or
                PlaybackStateCompat.ACTION_PLAY_PAUSE or
                PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                PlaybackStateCompat.ACTION_STOP

        private val SENTENCE_SPLIT_REGEX = Regex("[.!?]+")
        private val WHITESPACE_REGEX = Regex("\\s+")

        fun startForegroundNarration(context: Context) {
            val intent = Intent(context, TextToSpeechForegroundService::class.java).apply {
                action = ACTION_START_NARRATION
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun createBindIntent(context: Context): Intent {
            return Intent(context, TextToSpeechForegroundService::class.java)
        }

        fun splitIntoSentences(text: String): List<String> {
            return text.split(SENTENCE_SPLIT_REGEX)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        }

        fun truncateToMaxWords(text: String, maxWords: Int = MAX_NOTIFICATION_WORDS): String {
            val normalized = text.trim()
            if (normalized.isEmpty() || maxWords <= 0) {
                return ""
            }
            val words = normalized.split(WHITESPACE_REGEX)
            return if (words.size <= maxWords) {
                words.joinToString(" ")
            } else {
                words.take(maxWords).joinToString(" ") + "\u2026"
            }
        }
    }
}
