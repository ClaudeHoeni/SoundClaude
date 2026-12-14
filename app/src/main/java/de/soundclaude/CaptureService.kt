package de.soundclaude

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build

/** Android verlangt für das Mitschneiden des Handy-Tons einen Vordergrund-Dienst mit Hinweis in der Statusleiste. */
class CaptureService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("capture", "Handy-Ton aufnehmen", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "capture").setContentTitle("SoundClaude nimmt den Handy-Ton auf")
            .setSmallIcon(android.R.drawable.presence_audio_online).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(1, n)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra("data", Intent::class.java) else @Suppress("DEPRECATION") intent?.getParcelableExtra("data")
        val p = try { data?.let { getSystemService(MediaProjectionManager::class.java).getMediaProjection(intent!!.getIntExtra("code", 0), it) } } catch (e: Exception) { null }
        onReady?.invoke(p); onReady = null
        if (p == null) stopSelf()
        return START_NOT_STICKY
    }

    companion object { @Volatile var onReady: ((MediaProjection?) -> Unit)? = null }
}
