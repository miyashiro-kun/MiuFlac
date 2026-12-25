package com.ian.miuflac

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.*
import kotlinx.coroutines.*

/** Keeps the process and CPU awake while converting or downloading, and shows the progress. */
class ConvertService : Service() {
    private val scope = MainScope()
    private var job: Job? = null
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val vm = Converter.get(application)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("convert", "Konversi", NotificationManager.IMPORTANCE_LOW))
        val first = note("Menyiapkan…", if (vm.busy) 0 else -1, true)
        if (Build.VERSION.SDK_INT >= 35 && vm.busy) startForeground(1, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
        else if (Build.VERSION.SDK_INT >= 29) startForeground(1, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(1, first)
        if (lock == null) lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "miuflac:convert")
            .apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        job?.cancel()
        job = scope.launch {
            while (vm.working) {
                if (vm.busy) {
                    val percent = ((vm.stage + vm.fraction.coerceIn(0f, 1f)) * 100 / STAGES.size).toInt()
                    manager.notify(1, note("File ${vm.current} dari ${vm.queue.size}: " +
                        STAGES[vm.stage.coerceAtMost(STAGES.lastIndex)], percent, true))
                } else manager.notify(1, note(vm.importing ?: "Menyiapkan unduhan…", -1, true))
                delay(1000)
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            manager.notify(2, note(vm.summary, 0, false))
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun note(text: String, percent: Int, running: Boolean): Notification {
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "convert")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(if (!running) "MiuFlac selesai"
                else if (percent < 0) "MiuFlac sedang mengunduh" else "MiuFlac sedang mengonversi")
            .setContentText(text).setContentIntent(open)
            .setOnlyAlertOnce(true).setOngoing(running).setAutoCancel(!running)
            .apply { if (running) setProgress(100, percent.coerceAtLeast(0), percent < 0) }
            .build()
    }

    // Android 15 limits how long this service type may run
    override fun onTimeout(startId: Int, fgsType: Int) {
        Converter.get(application).stop()
        Converter.get(application).cancelDownloads()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        lock?.release()
    }
}
