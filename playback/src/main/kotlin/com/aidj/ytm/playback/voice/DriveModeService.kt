package com.aidj.ytm.playback.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.aidj.ytm.core.model.VoiceTriggerSource
import com.aidj.ytm.playback.AiDjMediaLibraryService
import com.aidj.ytm.playback.AiDjOrchestrator
import com.aidj.ytm.playback.R
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Drive Mode: a microphone-type foreground service. While it runs, Android lets AI DJ use the
 * microphone with the phone locked or Android Auto in front, which is what makes ⏮ / "Talk to DJ"
 * and the offline "Hey DJ" wake word work hands-free.
 *
 * Android only allows starting it while the app is visible, from the home-screen widget, from a
 * launcher shortcut (which opens the app) or from this service's own notification.
 */
@AndroidEntryPoint
class DriveModeService : Service() {

    @Inject
    lateinit var controller: DriveModeController

    @Inject
    lateinit var coordinator: VoiceTurnCoordinator

    @Inject
    lateinit var orchestrator: AiDjOrchestrator

    private var running = false
    private var mediaControllerFuture: ListenableFuture<MediaController>? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopDriveMode()
                return START_NOT_STICKY
            }
            ACTION_TALK -> {
                if (!running && !startDriveMode(startMusic = false)) return START_NOT_STICKY
                coordinator.onTalkTrigger(VoiceTriggerSource.NOTIFICATION)
            }
            else -> {
                if (!running && !startDriveMode(startMusic = intent?.getBooleanExtra(EXTRA_START_MUSIC, false) == true)) {
                    return START_NOT_STICKY
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startDriveMode(startMusic: Boolean): Boolean {
        ensureChannel(this)
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
            )
        } catch (e: Exception) {
            // ForegroundServiceStartNotAllowedException / SecurityException: started from the background.
            controller.reportError(
                "Android blocked Drive Mode from starting in the background. Open AI DJ and tap Drive Mode " +
                    "(or use the home-screen widget). Details: ${e.javaClass.simpleName}",
            )
            stopSelf()
            return false
        }
        running = true
        controller.markStarted()
        coordinator.onDriveModeStarted()
        connectMediaSession(startMusic)
        return true
    }

    /** Makes sure the media service is alive (and optionally starts the radio) so voice commands have a player. */
    private fun connectMediaSession(startMusic: Boolean) {
        val token = SessionToken(this, ComponentName(this, AiDjMediaLibraryService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        mediaControllerFuture = future
        future.addListener(
            {
                if (startMusic && runCatching { future.get() }.isSuccess) {
                    val playing = orchestrator.liveState.value.isPlaying
                    if (!playing) orchestrator.resumeOrStartDefaultStation()
                }
            },
            MoreExecutors.directExecutor(),
        )
    }

    private fun stopDriveMode() {
        running = false
        coordinator.onDriveModeStopped()
        controller.markStopped()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (running) {
            running = false
            coordinator.onDriveModeStopped()
            controller.markStopped()
        }
        mediaControllerFuture?.let { MediaController.releaseFuture(it) }
        mediaControllerFuture = null
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val talk = PendingIntent.getService(
            this,
            1,
            Intent(this, DriveModeService::class.java).setAction(ACTION_TALK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            2,
            Intent(this, DriveModeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 3, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dj_mic)
            .setContentTitle("AI DJ Drive Mode is on")
            .setContentText("Say \"Hey DJ\" or press ⏮ to talk to your DJ.")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(R.drawable.ic_dj_mic, "Talk to DJ", talk)
            .addAction(0, "Stop Drive Mode", stop)
            .build()
    }

    companion object {
        const val ACTION_START = "com.aidj.ytm.drive.START"
        const val ACTION_STOP = "com.aidj.ytm.drive.STOP"
        const val ACTION_TALK = "com.aidj.ytm.drive.TALK"
        const val EXTRA_START_MUSIC = "start_music"

        private const val CHANNEL_ID = "drive_mode"
        private const val NOTIFICATION_ID = 4242

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = ContextCompat.getSystemService(context, NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Drive Mode", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Keeps the microphone ready for hands-free DJ voice commands"
                        setShowBadge(false)
                    },
                )
            }
        }

        /** Intent for widgets / shortcuts: starts Drive Mode and the radio. */
        fun startIntent(context: Context, startMusic: Boolean = true): Intent =
            Intent(context, DriveModeService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_START_MUSIC, startMusic)
    }
}
