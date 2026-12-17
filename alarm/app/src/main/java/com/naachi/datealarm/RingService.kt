package com.naachi.datealarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.KeyguardManager
import android.app.Service
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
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
    private var banner: View? = null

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
        // スマホを使っている最中（画面がついていてロックされていない）は、画面のいちばん上に帯を出す。
        // ロック中・画面が消えているときは、今までどおり画面いっぱいの止める画面を出す
        val inUse = getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (!(inUse && showBanner())) {
            try {
                startActivity(Intent(this, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { }
        }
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
            .setContentText("ここをタップすると止まります")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(stop)
            .setDeleteIntent(stop)
            .setFullScreenIntent(full, true)
            .addAction(Notification.Action.Builder(null, "止める", stop).build())
            .addAction(Notification.Action.Builder(null, "5分後にもう一度", snooze).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(1, n)
    }

    /** 画面の上の帯（「他のアプリの上に表示」の許可があるときだけ）。帯のどこを押しても止まる */
    private fun showBanner(): Boolean {
        if (!Settings.canDrawOverlays(this)) return false
        removeBanner()
        return try {
            val red = Color.rgb(216, 52, 43)
            val t = SimpleDateFormat("H:mm", Locale.JAPAN).format(Date(ringingAt))
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(36, 90, 24, 30)
                background = GradientDrawable().apply { setColor(red); cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, 40f, 40f, 40f, 40f) }
                setOnClickListener { act(STOP) }
            }
            row.addView(TextView(this).apply {
                text = "⏰ $t  " + ringingLabel.ifBlank { "アラーム" } + "\nタップで止める"
                textSize = 18f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(Button(this).apply {
                text = "5分後"; textSize = 15f; isAllCaps = false; setTextColor(Color.WHITE)
                background = GradientDrawable().apply { cornerRadius = 30f; setStroke(4, Color.WHITE); setColor(Color.TRANSPARENT) }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 120).apply { setMargins(12, 0, 0, 0) }
                setOnClickListener { act(SNOOZE) }
            })
            row.addView(Button(this).apply {
                text = "止める"; textSize = 17f; isAllCaps = false; setTextColor(red); setTypeface(typeface, Typeface.BOLD)
                background = GradientDrawable().apply { cornerRadius = 30f; setColor(Color.WHITE) }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 120).apply { setMargins(16, 0, 0, 0) }
                setOnClickListener { act(STOP) }
            })
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP }
            getSystemService(WindowManager::class.java).addView(row, lp)
            banner = row; true
        } catch (e: Exception) { banner = null; false }
    }

    private fun act(a: String) { startService(Intent(this, RingService::class.java).setAction(a)) }

    private fun removeBanner() {
        val v = banner ?: return
        try { getSystemService(WindowManager::class.java).removeView(v) } catch (e: Exception) { }
        banner = null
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
        removeBanner()
        stopSoundOnly()
        ringingId = -1
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { removeBanner(); stopSoundOnly(); ringingId = -1; super.onDestroy() }
}
