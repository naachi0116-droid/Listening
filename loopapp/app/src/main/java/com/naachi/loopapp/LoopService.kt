package com.naachi.loopapp

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Base64

/**
 * アプリが裏に回っても（画面が消えても）止まらないようにするための常駐サービス。
 * ・車やイヤホンのボタン（再生・一時停止・前・次）を受けて、画面の中のアプリ（WebView）に渡す
 * ・車の画面に出す文字（曲名＝英文、アーティスト＝和訳）と画像を受け取って車に送る
 * ・マイクの種類も付けておくので、画面が消えていても「次」2回で AI と話せる
 */
class LoopService : Service() {
    companion object {
        var instance: LoopService? = null
        var toWeb: ((String) -> Unit)? = null
        private const val CH = "loop"
    }

    lateinit var session: MediaSession
    private var playing = false
    private var title = "ループリスニング"; private var artist = ""; private var album = ""
    private var art: android.graphics.Bitmap? = null
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "再生中", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        session = MediaSession(this, "loop").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { send("play") }
                override fun onPause() { send("pause") }
                override fun onStop() { send("stop") }
                override fun onSkipToNext() { send("nexttrack") }
                override fun onSkipToPrevious() { send("previoustrack") }
                override fun onFastForward() { send("seekforward") }
                override fun onRewind() { send("seekbackward") }
            })
            isActive = true
        }
        pushState()
        // 画面が消えてもアプリの中身（音声・AI会話）が止まらないように、CPU だけ起こしておく（画面は消えたまま）
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "loop:play").apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        return START_STICKY
    }

    fun goForeground() {
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or (if (mic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, note(), type) else startForeground(1, note())
        } catch (e: Exception) {
            try { if (Build.VERSION.SDK_INT >= 29) startForeground(1, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) } catch (_: Exception) { }
        }
    }

    private fun send(a: String) { toWeb?.invoke(a) }

    private fun note(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title.ifBlank { "ループリスニング" })
            .setContentText(artist)
            .setLargeIcon(art)
            .setContentIntent(open)
            .setOngoing(true)
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken))
            .build()
    }

    fun setMeta(t: String, a: String, al: String, artData: String) {
        title = t; artist = a; album = al
        if (artData.startsWith("data:")) {
            try { val b = Base64.decode(artData.substringAfter(","), Base64.DEFAULT); art = BitmapFactory.decodeByteArray(b, 0, b.size) } catch (e: Exception) { }
        } else if (artData.isEmpty()) art = null
        val m = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, t)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, a)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, al)
        art?.let { m.putBitmap(MediaMetadata.METADATA_KEY_ART, it); m.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
        session.setMetadata(m.build())
        refresh()
    }

    fun setPlaying(p: Boolean) {
        playing = p
        pushState()
        try { if (p) wake?.acquire(6 * 60 * 60 * 1000L) else wake?.release() } catch (e: Exception) { }
        refresh()
    }

    private fun pushState() {
        val acts = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND
        session.setPlaybackState(PlaybackState.Builder().setActions(acts)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build())
    }

    private fun refresh() { try { getSystemService(NotificationManager::class.java).notify(1, note()) } catch (e: Exception) { } }

    override fun onDestroy() {
        try { wake?.release() } catch (e: Exception) { }
        session.release(); instance = null
        super.onDestroy()
    }
}
