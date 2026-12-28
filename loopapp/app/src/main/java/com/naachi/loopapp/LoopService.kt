package com.naachi.loopapp

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.media.browse.MediaBrowser
import android.service.media.MediaBrowserService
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
class LoopService : MediaBrowserService() {
    companion object {
        var instance: LoopService? = null
        private const val CH = "loop"
        const val URL = "https://naachi0116-droid.github.io/Listening/loop/?app=1"
        /** 画面（アクティビティ）が閉じても消えないように、WebView はここ（常駐側）で持つ */
        var web: android.webkit.WebView? = null
        var webReady = false
        val ui = android.os.Handler(android.os.Looper.getMainLooper())

        class Bridge {
            @android.webkit.JavascriptInterface fun setMeta(t: String, a: String, al: String, art: String) { ui.post { instance?.setMeta(t, a, al, art) } }
            @android.webkit.JavascriptInterface fun setState(playing: Boolean) { ui.post { instance?.setPlaying(playing) } }
            @android.webkit.JavascriptInterface fun setLibrary(json: String) { ui.post { instance?.setLibrary(json) } }
            @android.webkit.JavascriptInterface fun ready() { ui.post { instance?.onWebReady() } }
            @android.webkit.JavascriptInterface fun audioNormal() { ui.post { instance?.audioNormal() } }
            @android.webkit.JavascriptInterface fun setPos(pos: Double, dur: Double, rate: Double, playing: Boolean) { ui.post { instance?.setPos(pos, dur, rate, playing) } }
            @android.webkit.JavascriptInterface fun version(): String = "4"
            /** ポッドキャストの一覧・音声を、ブラウザの制限（CORS）なしで取りに行ける */
            @android.webkit.JavascriptInterface fun proxyOk(): Boolean = true
        }

        /** https://loopproxy.local/p?u=<元のURL> を、アプリが代わりに取りに行って返す */
        fun proxy(r: android.webkit.WebResourceRequest): android.webkit.WebResourceResponse? {
            if (r.url.host != "loopproxy.local") return null
            val cors = mapOf("Access-Control-Allow-Origin" to "*", "Access-Control-Allow-Headers" to "*")
            if (r.method == "OPTIONS") return android.webkit.WebResourceResponse("text/plain", null, 204, "No Content", cors, java.io.ByteArrayInputStream(ByteArray(0)))
            return try {
                var target = r.url.getQueryParameter("u") ?: throw Exception("no url")
                var c: java.net.HttpURLConnection
                var n = 0
                while (true) {
                    c = java.net.URL(target).openConnection() as java.net.HttpURLConnection
                    c.instanceFollowRedirects = false
                    c.connectTimeout = 20000; c.readTimeout = 60000
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) LoopListening/1.0")
                    val code = c.responseCode
                    if (code in 300..399 && n < 8) {
                        val loc = c.getHeaderField("Location") ?: break
                        target = java.net.URL(java.net.URL(target), loc).toString(); c.disconnect(); n++; continue
                    }
                    break
                }
                val code = c.responseCode
                val type = (c.contentType ?: "application/octet-stream").substringBefore(";").trim()
                val h = HashMap(cors); c.contentLengthLong.takeIf { it > 0 }?.let { h["Content-Length"] = it.toString() }
                val body = if (code >= 400) (c.errorStream ?: java.io.ByteArrayInputStream(ByteArray(0))) else c.inputStream
                android.webkit.WebResourceResponse(type, null, code, if (code >= 400) "Error" else "OK", h, body)
            } catch (e: Exception) {
                android.webkit.WebResourceResponse("text/plain", "utf-8", 502, "Bad Gateway", cors, java.io.ByteArrayInputStream((e.message ?: "error").toByteArray()))
            }
        }

        @android.annotation.SuppressLint("SetJavaScriptEnabled")
        fun ensureWeb(ctx: android.content.Context): android.webkit.WebView {
            web?.let { return it }
            val w = android.webkit.WebView(android.content.MutableContextWrapper(ctx.applicationContext))
            w.setBackgroundColor(android.graphics.Color.parseColor("#0f1115"))
            w.settings.apply {
                javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false; allowFileAccess = true
            }
            w.addJavascriptInterface(Bridge(), "LoopNative")
            // オフライン用の仕組み（サービスワーカー）を通る通信も、同じように代わりに取りに行く
            if (Build.VERSION.SDK_INT >= 24) try {
                android.webkit.ServiceWorkerController.getInstance().setServiceWorkerClient(object : android.webkit.ServiceWorkerClient() {
                    override fun shouldInterceptRequest(r: android.webkit.WebResourceRequest) = proxy(r)
                })
            } catch (e: Exception) { }
            w.webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldInterceptRequest(v: android.webkit.WebView, r: android.webkit.WebResourceRequest) = proxy(r)
            }
            webReady = false
            w.loadUrl(URL)
            web = w
            return w
        }

        /** 車・イヤホンのボタン → WebView の中のアプリへ */
        fun toWeb(a: String) { ui.post { web?.evaluateJavascript("window.__nativeMedia && __nativeMedia('$a')", null) } }
    }

    lateinit var session: MediaSession
    private var playing = false
    private var posMs = 0L; private var durMs = 0L; private var rate = 1f
    private var lastMeta: MediaMetadata.Builder? = null
    private var title = "ループリスニング"; private var artist = ""; private var album = ""
    private var art: android.graphics.Bitmap? = null
    private var wake: PowerManager.WakeLock? = null

    // Android Auto の「メディア」にこのアプリを出すための入口（中身の一覧は「今の教材」1つだけ）
    override fun onGetRoot(pkg: String, uid: Int, hints: android.os.Bundle?) : MediaBrowserService.BrowserRoot = MediaBrowserService.BrowserRoot("root", null)
    override fun onLoadChildren(parent: String, result: MediaBrowserService.Result<MutableList<MediaBrowser.MediaItem>>) {
        val out = mutableListOf<MediaBrowser.MediaItem>()
        val d = android.media.MediaDescription.Builder().setMediaId("now").setTitle("▶ 今の教材を続ける").setSubtitle(title.ifBlank { "前回の続き" }).build()
        out += MediaBrowser.MediaItem(d, MediaBrowser.MediaItem.FLAG_PLAYABLE)
        // ライブラリの教材（アプリから送られてきた一覧、最近開いた順）
        try {
            val a = org.json.JSONArray(lib)
            for (i in 0 until a.length()) { val o = a.getJSONObject(i)
                val dd = android.media.MediaDescription.Builder().setMediaId("item:" + o.optString("id")).setTitle(o.optString("t")).setSubtitle(o.optString("s")).build()
                out += MediaBrowser.MediaItem(dd, MediaBrowser.MediaItem.FLAG_PLAYABLE) }
        } catch (e: Exception) { }
        result.sendResult(out)
    }
    private var lib = "[]"
    fun setLibrary(json: String) {
        if (json == lib) return
        lib = json
        getSharedPreferences("loop", MODE_PRIVATE).edit().putString("lib", json).apply()
        try { notifyChildrenChanged("root") } catch (e: Exception) { }
    }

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
                override fun onPlayFromMediaId(id: String?, extras: android.os.Bundle?) {
                    if (id != null && id.startsWith("item:")) send("open:" + id.removePrefix("item:")) else send("play") }
                override fun onCustomAction(action: String, extras: android.os.Bundle?) { send("custom:$action") }
                override fun onSeekTo(ms: Long) { send("seekto:" + (ms / 1000.0)); posMs = ms; pushState() }
            })
            isActive = true
        }
        sessionToken = session.sessionToken
        lib = getSharedPreferences("loop", MODE_PRIVATE).getString("lib", "[]") ?: "[]"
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

    // アプリを開かずに車から操作したとき：中身（WebView）を裏で立ち上げ、準備ができてから命令を渡す
    private val pending = mutableListOf<String>()
    private fun send(a: String) {
        if (web != null && webReady) { toWeb(a); return }
        pending += a
        if (web == null) ensureWeb(this)
        // 車には「読み込み中」と伝えておく（何も返さないと「選択内容を読み込めませんでした」になる）
        session.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP)
            .setState(PlaybackState.STATE_BUFFERING, 0, 0f).build())
        try { startForegroundService(Intent(this, LoopService::class.java)) } catch (e: Exception) { }
        ui.removeCallbacks(giveUp); ui.postDelayed(giveUp, 25000)
    }
    private val giveUp = Runnable { if (!webReady) { pending.clear(); pushState() } }
    /** 音の出口を「音楽」に戻す（AI会話でマイクを使ったあと、通話用のままになっていることがあるため） */
    fun audioNormal() {
        try { val am = getSystemService(android.media.AudioManager::class.java)
            if (am.mode != android.media.AudioManager.MODE_NORMAL) am.mode = android.media.AudioManager.MODE_NORMAL
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice()
            @Suppress("DEPRECATION") if (am.isBluetoothScoOn) { am.stopBluetoothSco(); am.isBluetoothScoOn = false }
        } catch (e: Exception) { }
    }

    fun onWebReady() {
        webReady = true
        ui.removeCallbacks(giveUp)
        val l = pending.toList(); pending.clear()
        l.forEachIndexed { i, a -> ui.postDelayed({ toWeb(a) }, 300L + i * 300L) }
    }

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
        if (durMs > 0) m.putLong(MediaMetadata.METADATA_KEY_DURATION, durMs)
        lastMeta = m
        session.setMetadata(m.build())
        refresh()
    }

    /** 再生バー：全体の長さと今の場所 */
    fun setPos(pos: Double, dur: Double, r: Double, p: Boolean) {
        posMs = (pos * 1000).toLong(); rate = r.toFloat()
        val d = (dur * 1000).toLong()
        if (d > 0 && Math.abs(d - durMs) > 1500) { durMs = d; lastMeta?.let { it.putLong(MediaMetadata.METADATA_KEY_DURATION, durMs); session.setMetadata(it.build()) } }
        if (p != playing) setPlaying(p) else pushState()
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
            PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_SEEK_TO
        // 車の画面（Android Auto）に出す自分のボタン：AIに質問・遅く・標準・速く
        val b = PlaybackState.Builder().setActions(acts)
            .addCustomAction(PlaybackState.CustomAction.Builder("ai", "AIに質問", R.drawable.ic_ai).build())
            .addCustomAction(PlaybackState.CustomAction.Builder("slow", "遅く", R.drawable.ic_slow).build())
            .addCustomAction(PlaybackState.CustomAction.Builder("normal", "標準の速さ", R.drawable.ic_normal).build())
            .addCustomAction(PlaybackState.CustomAction.Builder("fast", "速く", R.drawable.ic_fast).build())
        session.setPlaybackState(b
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, if (durMs > 0) posMs else PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                if (playing) rate else 0f, android.os.SystemClock.elapsedRealtime()).build())
    }

    private fun refresh() { try { getSystemService(NotificationManager::class.java).notify(1, note()) } catch (e: Exception) { } }

    override fun onDestroy() {
        try { wake?.release() } catch (e: Exception) { }
        session.release(); instance = null
        try { web?.destroy() } catch (e: Exception) { }
        web = null
        super.onDestroy()
    }
}
