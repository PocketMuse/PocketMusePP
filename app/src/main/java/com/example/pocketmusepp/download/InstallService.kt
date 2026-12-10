package com.example.pocketmusepp.download

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.PowerManager
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import com.example.pocketmusepp.MainActivity
import com.example.pocketmusepp.PocketMuseApp
import com.example.pocketmusepp.TextModel
import kotlinx.coroutines.*

internal fun ModelInstall.progressText(context: Context): String {
    if (stage != Stage.Downloading && stage != Stage.Converting) return error?.message ?: stage.label
    val amount = total?.takeIf { it > 0 }?.let { "${(bytes.toDouble() * 100 / it).toInt()}%" }
        ?: Formatter.formatShortFileSize(context, bytes)
    return "${stage.label} · $amount"
}

class InstallService : Service() {
    private val installs get() = (application as PocketMuseApp).installs
    private val textModels get() = (application as PocketMuseApp).textModels
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var draining = false
    private var latest = 0
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "모델 다운로드 및 양자화", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latest = startId
        if (intent?.action == CANCEL) installs.cancel(intent.getLongExtra(ID, -1))
        if (intent?.action == PAUSE_TEXT) textModels.pause()
        if (draining) return START_NOT_STICKY
        try {
            startForeground(NOTICE, notification(null), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (_: IllegalStateException) {
            textModels.interrupted()
            installs.markInterrupted()
            stopSelf()
            return START_NOT_STICKY
        } catch (_: SecurityException) {
            textModels.interrupted()
            installs.markInterrupted()
            stopSelf()
            return START_NOT_STICKY
        }
        draining = true
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketMuse:install")
            .apply { acquire(6 * 60 * 60 * 1000L) }
        scope.launch {
            try {
                do {
                    val started = latest
                    installs.drain { item ->
                        if (isActive && item.stage != Stage.Ready) notifications.notify(NOTICE, notification(item))
                    }
                    textModels.drain { percent ->
                        if (isActive) notifications.notify(NOTICE, notification(null, percent))
                    }
                } while (started != latest)
            } finally {
                draining = false
                releaseWakeLock()
                stopSelfResult(latest)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        scope.cancel()
        releaseWakeLock()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        textModels.interrupted()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun notification(item: ModelInstall?, textPercent: Int? = null): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(item?.request?.modelName ?: "모델 준비 중")
            .setContentText(item?.progressText(this))
            .setOnlyAlertOnce(true).setOngoing(true).setContentIntent(open)
        if (textPercent != null) {
            val pause = Intent(this, InstallService::class.java).setAction(PAUSE_TEXT)
            builder.setContentTitle(TextModel.TwoB.label).setContentText("다운로드 · $textPercent%")
                .setProgress(100, textPercent, false)
                .addAction(0, "일시 중지", PendingIntent.getService(this, 0, pause, PendingIntent.FLAG_IMMUTABLE))
        } else if (item != null) {
            val total = item.total ?: 0
            builder.setProgress(100, if (total > 0) (100.0 * item.bytes / total).toInt() else 0, total <= 0)
            if (item.stage != Stage.Registering) {
                val cancel = Intent(this, InstallService::class.java).setAction(CANCEL).putExtra(ID, item.id)
                builder.addAction(0, "취소", PendingIntent.getService(this, item.id.toInt(), cancel,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
        }
        return builder.build()
    }

    private companion object {
        const val CHANNEL = "model-installs"
        const val NOTICE = 32
        const val CANCEL = "cancel"
        const val PAUSE_TEXT = "pause-text"
        const val ID = "install-id"
    }
}
