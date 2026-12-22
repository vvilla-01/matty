package ceo.villa.matty.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import ceo.villa.matty.MainActivity
import ceo.villa.matty.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * How many videos are being made smaller, or uploading once made smaller. Each [take] is let go
 * once by its [Hold.release]; a second release does nothing, so the count never drifts.
 */
class VideoWorkCount {
    private val count = MutableStateFlow(0)
    val value: StateFlow<Int> = count.asStateFlow()

    inner class Hold internal constructor() {
        private val held = AtomicBoolean(true)
        fun release() { if (held.compareAndSet(true, false)) count.update { maxOf(0, it - 1) } }
    }

    fun take(): Hold { count.update { it + 1 }; return Hold() }
}

/**
 * When the service stops: with its latest start, whenever the count is zero. Asked on every start
 * and on every change of the count, so a start that arrives after the count reached zero stops it
 * too (Android ignores a stop with any start but the latest).
 */
internal class VideoWorkStops {
    private var lastStart = 0

    /** A start [startId] arrived while the count is [count]: the start to stop with, or null to stay. */
    fun started(startId: Int, count: Int): Int? {
        lastStart = startId
        return startId.takeIf { count == 0 }
    }

    /** The count is now [count]: the start to stop with, or null to stay. */
    fun counted(count: Int): Int? = lastStart.takeIf { count == 0 && it != 0 }
}

/**
 * Keeps Matty working while a video is made smaller and while a video made smaller uploads, with
 * Matty in the background: Android would otherwise freeze the work a few seconds after Matty
 * leaves the screen. A foreground service of the media processing kind, with its notification
 * ("Preparing a video"), up while [count] is above zero. It holds a wake lock while it is up, so
 * the work also carries on with the screen off. It has nothing to do with the chat's connection.
 */
class VideoWorkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null
    private val stops = VideoWorkStops()
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Preparing videos", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while a video is made smaller and sent, so it carries on with Matty in the background"
                setShowBadge(false)
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Started as a foreground service: it has to become one, even when it's about to go.
        runCatching { startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING) }
            .onFailure { stopSelf(startId); return START_NOT_STICKY }
        // The screen going off mustn't put the work to sleep with it.
        if (wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "matty:video").apply {
            setReferenceCounted(false)
            acquire(MAX_AWAKE_MS)
        }
        // Only the latest start stops it, so each start looks at the count again itself.
        stops.started(startId, count.value.value)?.let { stopSelf(it) }
        if (watching == null) watching = scope.launch { count.value.collect { n -> stops.counted(n)?.let { stopSelf(it) } } }
        return START_NOT_STICKY
    }

    /** Android's own limit on media processing in the background (hours): the work goes with it. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        letGo()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        letGo()
        super.onDestroy()
    }

    private fun letGo() {
        wake?.let { runCatching { if (it.isHeld) it.release() } }
        wake = null
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_matty)
        .setContentTitle("Preparing a video")
        .setOngoing(true)
        .setSilent(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .build()

    companion object {
        private const val CHANNEL = "video_work"
        private const val NOTIFICATION_ID = 7010
        /** The wake lock's limit: Android's own limit on media processing in the background, 6 hours. */
        private const val MAX_AWAKE_MS = 6 * 60 * 60 * 1000L

        val count = VideoWorkCount()

        /**
         * One video's work, from the moment it is picked (with Matty on screen, as Android asks)
         * until it is sent, fails or turns out to need no work: release the hold then. When the
         * service can't be started the work still goes on, only not with Matty in the background.
         */
        fun hold(context: Context): VideoWorkCount.Hold {
            val hold = count.take()
            runCatching { context.startForegroundService(Intent(context, VideoWorkService::class.java)) }
            return hold
        }
    }
}
