package com.universalmedialibrary.services.tts

import android.app.Application
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.PlaybackStateCompat
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.ui.reader.TextToSpeechController
import com.universalmedialibrary.ui.reader.TtsState
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33])
class TextToSpeechForegroundServiceTest {

    private lateinit var serviceController: ServiceController<TextToSpeechForegroundService>
    private lateinit var service: TextToSpeechForegroundService
    private lateinit var mockTts: TextToSpeech
    private var capturedListener: UtteranceProgressListener? = null

    @Before
    fun setUp() {
        mockTts = mockk(relaxed = true)
        val listenerSlot = slot<UtteranceProgressListener>()
        every { mockTts.setOnUtteranceProgressListener(capture(listenerSlot)) } answers {
            capturedListener = listenerSlot.captured
            TextToSpeech.SUCCESS
        }
        every { mockTts.speak(any(), any(), any(), any()) } returns TextToSpeech.SUCCESS

        serviceController = Robolectric.buildService(TextToSpeechForegroundService::class.java)
        service = serviceController.create().get()
        service.ttsFactory = { _, initListener ->
            initListener.onInit(TextToSpeech.SUCCESS)
            mockTts
        }
    }

    @After
    fun tearDown() {
        serviceController.destroy()
    }

    @Test
    fun `truncateToMaxWords caps sentence text at 25 words`() {
        val thirtyWords = (1..THIRTY_WORDS).joinToString(" ") { "word$it" }
        val truncated = TextToSpeechForegroundService.truncateToMaxWords(thirtyWords)
        val expected = (1..TextToSpeechForegroundService.MAX_NOTIFICATION_WORDS)
            .joinToString(" ") { "word$it" } + "\u2026"

        assertThat(truncated).isEqualTo(expected)
        assertThat(truncated.trimEnd('\u2026').split(" ")).hasSize(
            TextToSpeechForegroundService.MAX_NOTIFICATION_WORDS
        )
    }

    @Test
    fun `truncateToMaxWords preserves text at or under 25 words`() {
        val shortSentence = "A brief sentence for lock screen display"
        assertThat(TextToSpeechForegroundService.truncateToMaxWords(shortSentence))
            .isEqualTo(shortSentence)
    }

    @Test
    fun `manifest registers TextToSpeechForegroundService with mediaPlayback type`() {
        val app = RuntimeEnvironment.getApplication()
        val component = ComponentName(app, TextToSpeechForegroundService::class.java)
        val serviceInfo = app.packageManager.getServiceInfo(component, PackageManager.GET_META_DATA)

        assertThat(serviceInfo.exported).isFalse()
        assertThat(serviceInfo.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            .isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
    }

    @Test
    fun `starting narration activates foreground notification, media session, audio focus, and wake lock`() {
        val longFirstSentence = (1..THIRTY_WORDS).joinToString(" ") { "token$it" }
        service.loadText("$longFirstSentence. Second sentence.", title = "Dune")
        service.initialize { }
        shadowOf(service.mainLooper).idle()

        service.play()
        shadowOf(service.mainLooper).idle()

        assertThat(service.playbackState.value.state).isEqualTo(TtsState.PLAYING)
        assertThat(service.isWakeLockHeld()).isTrue()
        assertThat(service.isAudioFocusHeld()).isTrue()
        assertThat(service.getMediaSession()?.isActive).isTrue()

        val shadowService = shadowOf(service)
        val notification = shadowService.lastForegroundNotification
        assertThat(notification).isNotNull()
        assertThat(shadowService.lastForegroundNotificationId)
            .isEqualTo(TextToSpeechForegroundService.NOTIFICATION_ID)
        assertThat(notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
            .isEqualTo("Dune")
        assertThat(notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString())
            .isEqualTo("Sentence 1 / 2")

        val notificationBody = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertThat(notificationBody.trimEnd('\u2026').split(" "))
            .hasSize(TextToSpeechForegroundService.MAX_NOTIFICATION_WORDS)
        assertThat(notification.actions).hasLength(EXPECTED_ACTION_COUNT)
        assertThat(notification.deleteIntent).isNotNull()

        val metadata = service.lastMediaMetadata
        assertThat(metadata?.getString(MediaMetadataCompat.METADATA_KEY_TITLE)).isEqualTo("Dune")
        assertThat(metadata?.getString(MediaMetadataCompat.METADATA_KEY_ARTIST)).isEqualTo("Sentence 1 / 2")
        assertThat(service.lastPlaybackStateCompat?.state)
            .isEqualTo(PlaybackStateCompat.STATE_PLAYING)
        val actions = service.lastPlaybackStateCompat?.actions ?: 0L
        assertThat(actions and PlaybackStateCompat.ACTION_PLAY).isNotEqualTo(0L)
        assertThat(actions and PlaybackStateCompat.ACTION_PAUSE).isNotEqualTo(0L)
        assertThat(actions and PlaybackStateCompat.ACTION_SKIP_TO_NEXT).isNotEqualTo(0L)
        assertThat(actions and PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS).isNotEqualTo(0L)
        assertThat(actions and PlaybackStateCompat.ACTION_STOP).isNotEqualTo(0L)
    }

    @Test
    fun `pausing narration halts speech and immediately releases wake lock`() {
        service.loadText("First sentence. Second sentence.", title = "Foundation")
        service.initialize { }
        shadowOf(service.mainLooper).idle()
        service.play()
        shadowOf(service.mainLooper).idle()

        assertThat(service.isWakeLockHeld()).isTrue()

        service.pause()
        shadowOf(service.mainLooper).idle()

        assertThat(service.playbackState.value.state).isEqualTo(TtsState.PAUSED)
        assertThat(service.isWakeLockHeld()).isFalse()
        assertThat(service.isAudioFocusHeld()).isFalse()
        assertThat(service.lastPlaybackStateCompat?.state)
            .isEqualTo(PlaybackStateCompat.STATE_PAUSED)
        verify { mockTts.stop() }
    }

    @Test
    fun `notification transport intents control skip next, skip previous, pause, play, and stop`() {
        service.loadText("One. Two. Three.", title = "Neuromancer")
        service.initialize { }
        shadowOf(service.mainLooper).idle()
        service.play()
        shadowOf(service.mainLooper).idle()

        service.onStartCommand(Intent(TextToSpeechForegroundService.ACTION_SKIP_NEXT), 0, 1)
        shadowOf(service.mainLooper).idle()
        assertThat(service.playbackState.value.currentSentenceIndex).isEqualTo(1)

        service.onStartCommand(Intent(TextToSpeechForegroundService.ACTION_SKIP_PREVIOUS), 0, 2)
        shadowOf(service.mainLooper).idle()
        assertThat(service.playbackState.value.currentSentenceIndex).isEqualTo(0)

        service.onStartCommand(Intent(TextToSpeechForegroundService.ACTION_PAUSE), 0, 3)
        shadowOf(service.mainLooper).idle()
        assertThat(service.playbackState.value.state).isEqualTo(TtsState.PAUSED)
        assertThat(service.isWakeLockHeld()).isFalse()

        service.onStartCommand(Intent(TextToSpeechForegroundService.ACTION_PLAY), 0, 4)
        shadowOf(service.mainLooper).idle()
        assertThat(service.playbackState.value.state).isEqualTo(TtsState.PLAYING)
        assertThat(service.isWakeLockHeld()).isTrue()

        service.onStartCommand(Intent(TextToSpeechForegroundService.ACTION_STOP), 0, 5)
        shadowOf(service.mainLooper).idle()
        assertThat(service.playbackState.value.state).isEqualTo(TtsState.IDLE)
        assertThat(service.isWakeLockHeld()).isFalse()
        assertThat(service.isAudioFocusHeld()).isFalse()
        assertThat(service.isTtsEngineActive()).isFalse()
        assertThat(shadowOf(service).isStoppedBySelf).isTrue()
        verify { mockTts.shutdown() }
    }

    @Test
    fun `finishing last sentence releases wake lock, audio focus, and stops foreground service`() {
        service.loadText("Only one sentence.", title = "Short Story")
        service.initialize { }
        shadowOf(service.mainLooper).idle()
        service.play()
        shadowOf(service.mainLooper).idle()

        capturedListener?.onStart("0")
        capturedListener?.onDone("0")
        shadowOf(service.mainLooper).idle()

        assertThat(service.playbackState.value.state).isEqualTo(TtsState.IDLE)
        assertThat(service.playbackState.value.progress).isEqualTo(1f)
        assertThat(service.isWakeLockHeld()).isFalse()
        assertThat(service.isAudioFocusHeld()).isFalse()
        assertThat(service.getMediaSession()?.isActive).isFalse()
        assertThat(shadowOf(service).isStoppedBySelf).isTrue()
    }

    @Test
    fun `audio focus denial prevents playback from starting`() {
        val audioManager = service.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        shadowOf(audioManager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        service.loadText("First sentence.", title = "Hyperion")
        service.initialize { }
        shadowOf(service.mainLooper).idle()
        service.play()
        shadowOf(service.mainLooper).idle()

        assertThat(service.playbackState.value.state).isEqualTo(TtsState.PAUSED)
        assertThat(service.isWakeLockHeld()).isFalse()
        verify(exactly = 0) { mockTts.speak(any(), any(), any(), any()) }
    }

    @Test
    fun `TextToSpeechController binds to foreground service and syncs sentence progress`() {
        val app = RuntimeEnvironment.getApplication()
        val binder = service.onBind(Intent(app, TextToSpeechForegroundService::class.java))
        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, TextToSpeechForegroundService::class.java),
            binder
        )

        val controller = TextToSpeechController(app)
        var initialized = false
        controller.loadText("Sentence one. Sentence two.", bookTitle = "Snow Crash")
        controller.initialize { initialized = it }
        shadowOf(app.mainLooper).idle()

        assertThat(initialized).isTrue()
        assertThat(controller.playbackState.value.totalSentences).isEqualTo(2)

        controller.play()
        shadowOf(app.mainLooper).idle()
        assertThat(controller.playbackState.value.state).isEqualTo(TtsState.PLAYING)
        assertThat(controller.playbackState.value.currentSentenceIndex).isEqualTo(0)

        // Simulate lock screen skip next on the service and verify controller syncs
        service.skipForward()
        shadowOf(app.mainLooper).idle()
        assertThat(controller.playbackState.value.currentSentenceIndex).isEqualTo(1)

        controller.release()
    }

    companion object {
        private const val THIRTY_WORDS = 30
        private const val EXPECTED_ACTION_COUNT = 4
    }
}
