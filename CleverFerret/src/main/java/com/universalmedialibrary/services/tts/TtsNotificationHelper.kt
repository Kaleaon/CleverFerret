package com.universalmedialibrary.services.tts

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.support.v4.media.session.MediaSessionCompat
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.universalmedialibrary.R

/**
 * Builds and manages the [NotificationCompat.MediaStyle] notification and channel
 * for [TextToSpeechForegroundService].
 */
internal class TtsNotificationHelper(
    private val context: Context
) {

    fun ensureNotificationChannel() {
        val notificationManager = context.getSystemService(NotificationManager::class.java) ?: return
        if (notificationManager.getNotificationChannel(TextToSpeechForegroundService.CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                TextToSpeechForegroundService.CHANNEL_ID,
                context.getString(R.string.notification_channel_tts_playback),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notification_channel_tts_playback_description)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    fun buildNotification(
        bookTitle: String,
        sentencePreview: String,
        sentenceCounter: String,
        isPlaying: Boolean,
        sessionToken: MediaSessionCompat.Token?
    ): Notification {
        val displayTitle = bookTitle.ifBlank { context.getString(R.string.tts_notification_default_title) }
        val stopIntent = createActionPendingIntent(TextToSpeechForegroundService.ACTION_STOP, REQUEST_CODE_STOP)
        val mediaStyle = buildMediaStyle(sessionToken, stopIntent)

        val builder = NotificationCompat.Builder(context, TextToSpeechForegroundService.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_media_notification)
            .setContentTitle(displayTitle)
            .setContentText(sentencePreview)
            .setSubText(sentenceCounter)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setOngoing(isPlaying)
            .setDeleteIntent(stopIntent)
            .setStyle(mediaStyle)

        addTransportActions(builder, isPlaying, stopIntent)
        attachContentIntent(builder)
        return builder.build()
    }

    private fun buildMediaStyle(
        sessionToken: MediaSessionCompat.Token?,
        stopIntent: PendingIntent
    ): MediaStyle {
        val style = MediaStyle()
            .setShowActionsInCompactView(
                COMPACT_ACTION_PREVIOUS,
                COMPACT_ACTION_PLAY_PAUSE,
                COMPACT_ACTION_NEXT
            )
            .setShowCancelButton(true)
            .setCancelButtonIntent(stopIntent)
        sessionToken?.let { style.setMediaSession(it) }
        return style
    }

    private fun addTransportActions(
        builder: NotificationCompat.Builder,
        isPlaying: Boolean,
        stopIntent: PendingIntent
    ) {
        val previousIntent = createActionPendingIntent(
            TextToSpeechForegroundService.ACTION_SKIP_PREVIOUS,
            REQUEST_CODE_PREVIOUS
        )
        val playPauseAction = if (isPlaying) {
            TextToSpeechForegroundService.ACTION_PAUSE
        } else {
            TextToSpeechForegroundService.ACTION_PLAY
        }
        val playPauseIntent = createActionPendingIntent(playPauseAction, REQUEST_CODE_PLAY_PAUSE)
        val playPauseIcon = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        val playPauseLabel = context.getString(
            if (isPlaying) R.string.tts_notification_action_pause else R.string.tts_notification_action_play
        )
        val nextIntent = createActionPendingIntent(
            TextToSpeechForegroundService.ACTION_SKIP_NEXT,
            REQUEST_CODE_NEXT
        )

        builder
            .addAction(
                R.drawable.ic_skip_previous,
                context.getString(R.string.tts_notification_action_previous),
                previousIntent
            )
            .addAction(playPauseIcon, playPauseLabel, playPauseIntent)
            .addAction(
                R.drawable.ic_skip_next,
                context.getString(R.string.tts_notification_action_next),
                nextIntent
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(R.string.tts_notification_action_stop),
                stopIntent
            )
    }

    private fun attachContentIntent(builder: NotificationCompat.Builder) {
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launchIntent ->
            val contentIntent = PendingIntent.getActivity(
                context,
                REQUEST_CODE_CONTENT,
                launchIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.setContentIntent(contentIntent)
        }
    }

    private fun createActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, TextToSpeechForegroundService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    companion object {
        private const val COMPACT_ACTION_PREVIOUS = 0
        private const val COMPACT_ACTION_PLAY_PAUSE = 1
        private const val COMPACT_ACTION_NEXT = 2

        private const val REQUEST_CODE_CONTENT = 100
        private const val REQUEST_CODE_PREVIOUS = 101
        private const val REQUEST_CODE_PLAY_PAUSE = 102
        private const val REQUEST_CODE_NEXT = 103
        private const val REQUEST_CODE_STOP = 104
    }
}
