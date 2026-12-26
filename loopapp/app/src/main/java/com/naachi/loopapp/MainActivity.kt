package com.naachi.loopapp

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * ループリスニングのアプリ版。中身は今までと同じウェブのアプリ（GitHub Pages）をそのまま表示する。
 * 違うのは、画面が消えていても止まらないこと（常駐サービス）と、車のボタン・マイクをアプリとして扱えること。
 */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var pendingMic: PermissionRequest? = null
    private val URL = "https://naachi0116-droid.github.io/Listening/loop/?app=1"

    inner class Bridge {
        @JavascriptInterface fun setMeta(t: String, a: String, al: String, art: String) { runOnUiThread { LoopService.instance?.setMeta(t, a, al, art) } }
        @JavascriptInterface fun setState(playing: Boolean) { runOnUiThread { LoopService.instance?.setPlaying(playing) } }
        @JavascriptInterface fun version(): String = "1"
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Color.parseColor("#0f1115")
        WebView.setWebContentsDebuggingEnabled(true)
        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#0f1115"))
        setContentView(web)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false   // ハンドルのボタンから始めた AI の声も止められない
            allowFileAccess = true
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        web.addJavascriptInterface(Bridge(), "LoopNative")
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url
                if (u.host == "naachi0116-droid.github.io") return false
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) { }
                return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(req: PermissionRequest) {
                runOnUiThread {
                    if (req.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) {
                        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) req.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                        else { pendingMic = req; requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2) }
                    } else req.deny()
                }
            }
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null); fileCb = cb
                val i = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                if (p.mode == FileChooserParams.MODE_OPEN_MULTIPLE) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                val types = p.acceptTypes.filter { it.isNotBlank() && it.contains("/") }
                if (types.isNotEmpty()) i.putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
                return try { startActivityForResult(Intent.createChooser(i, "ファイルを選ぶ"), 9); true } catch (e: Exception) { fileCb = null; false }
            }
        }
        // 車・イヤホンのボタン → 画面の中のアプリへ
        LoopService.toWeb = { a -> runOnUiThread { web.evaluateJavascript("window.__nativeMedia && __nativeMedia('$a')", null) } }
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) need += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) need += Manifest.permission.POST_NOTIFICATIONS
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 1)
        startForegroundService(Intent(this, LoopService::class.java))
        if (b != null) web.restoreState(b) else web.loadUrl(URL)
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        // マイクの許可が出たら、常駐サービスにマイクの種類を付け直す（画面が消えていてもマイクを使えるように）
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) LoopService.instance?.goForeground()
        pendingMic?.let { req ->
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) req.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) else req.deny()
        }
        pendingMic = null
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(rc: Int, res: Int, data: Intent?) {
        super.onActivityResult(rc, res, data)
        if (rc != 9) return
        val cb = fileCb ?: return; fileCb = null
        if (res != RESULT_OK || data == null) { cb.onReceiveValue(null); return }
        val list = mutableListOf<Uri>()
        data.clipData?.let { c -> for (k in 0 until c.itemCount) list += c.getItemAt(k).uri }
        if (list.isEmpty()) data.data?.let { list += it }
        cb.onReceiveValue(if (list.isEmpty()) null else list.toTypedArray())
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); web.saveState(o) }

    // 戻るボタンではアプリを閉じずに裏へ（再生を続ける）
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (web.canGoBack()) web.goBack() else moveTaskToBack(true) }

    // 画面が消えても web.onPause() は呼ばない（呼ぶと音声や AI 会話が止まる）
    override fun onDestroy() {
        LoopService.toWeb = null
        if (isFinishing) stopService(Intent(this, LoopService::class.java))
        web.destroy()
        super.onDestroy()
    }
}
