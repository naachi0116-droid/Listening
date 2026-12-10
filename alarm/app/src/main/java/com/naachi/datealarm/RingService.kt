package com.naachi.datealarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** アラームを鳴らす（目覚まし用の音量で鳴るので、マナーモードでも鳴る）。10分たったら自動で止まる */
class RingService : Service() {
    companion object {
        const val STOP = "stop"
        const val SNOOZE = "snooze"
        const val CH = "ring2"
        @Volatile var ringingId: Long = -1
        @Volatile var ringingLabel: String = ""
        @Volatile var ringingAt: Long = 0
    }

    private var player: MediaPlayer? = null
    private var vib: Vibrator? = null
    private var wake: PowerManager.WakeLock? = null
    private val ui = Handler(Looper.getMainLooper())
    private val autoStop = Runnable { stopRing() }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> { stopRing(); return START_NOT_STICKY }
            SNOOZE -> {
                val label = ringingLabel.ifBlank { "アラーム" }.removeSuffix("（スヌーズ）") + "（スヌーズ）"
                Store.add(this, System.currentTimeMillis() + 5 * 60_000L, label)
                stopRing(); return START_NOT_STICKY
            }
        }
        val id = intent?.getLongExtra("id", -1) ?: -1
        val a = Store.find(this, id)
        ringingId = id
        ringingLabel = a?.label ?: ""
        ringingAt = a?.at ?: System.currentTimeMillis()
        if (a != null) Store.setState(this, id, "done")

        startForegroundNow()
        startSound()
        try {
            startActivity(Intent(this, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { }
        ui.removeCallbacks(autoStop)
        ui.postDelayed(autoStop, 10 * 60_000L)
        return START_NOT_STICKY
    }

    private fun startForegroundNow() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH) == null) {
            val c = NotificationChannel(CH, "鳴っているアラーム", NotificationManager.IMPORTANCE_HIGH)
            c.setSound(null, null); c.enableVibration(false); c.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            nm.createNotificationChannel(c)
        }
        val fl = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val full = PendingIntent.getActivity(this, 1, Intent(this, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), fl)
        val stop = PendingIntent.getService(this, 2, Intent(this, RingService::class.java).setAction(STOP), fl)
        val snooze = PendingIntent.getService(this, 3, Intent(this, RingService::class.java).setAction(SNOOZE), fl)
        val t = SimpleDateFormat("H:mm", Locale.JAPAN).format(Date(ringingAt))
        val n = Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("⏰ $t " + ringingLabel.ifBlank { "アラーム" })
            .setContentText("タップして止める")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(full)
            .setFullScreenIntent(full, true)
            .addAction(Notification.Action.Builder(null, "止める", stop).build())
            .addAction(Notification.Action.Builder(null, "5分後にもう一度", snooze).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(1, n)
    }

    private fun startSound() {
        stopSoundOnly()
        try {
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "datealarm:ring").apply { acquire(11 * 60_000L) }
        } catch (e: Exception) { }
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(this@RingService, uri)
                isLooping = true
                prepare(); start()
            }
        } catch (e: Exception) { player = null }
        try {
            vib = getSystemService(Vibrator::class.java)
            vib?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 400), 0),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        } catch (e: Exception) { }
    }

    private fun stopSoundOnly() {
        try { player?.stop() } catch (e: Exception) { }
        try { player?.release() } catch (e: Exception) { }
        player = null
        try { vib?.cancel() } catch (e: Exception) { }
        try { if (wake?.isHeld == true) wake?.release() } catch (e: Exception) { }
    }

    private fun stopRing() {
        ui.removeCallbacks(autoStop)
        stopSoundOnly()
        ringingId = -1
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { stopSoundOnly(); ringingId = -1; super.onDestroy() }
}
