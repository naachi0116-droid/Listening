package com.naachi.datealarm

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.media.MediaRecorder
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar

/** 日付と時刻を指定して鳴らすアラーム。アプリを閉じても、スマホを再起動しても鳴る */
class MainActivity : Activity() {
    companion object { const val VOICE = "com.naachi.datealarm.VOICE" }
    private val red = Color.rgb(216, 52, 43)
    private val bg = Color.rgb(23, 23, 26)
    private val card = Color.rgb(36, 36, 41)
    private val mute = Color.rgb(165, 160, 155)
    private lateinit var list: LinearLayout
    private lateinit var warn: LinearLayout
    private lateinit var next: TextView
    private lateinit var aiBtn: Button
    private val prefs by lazy { getSharedPreferences("s", MODE_PRIVATE) }
    private val ui = Handler(Looper.getMainLooper())
    private val tick = object : Runnable { override fun run() { renderNext(); ui.postDelayed(this, 1000) } }
    private val W = arrayOf("日", "月", "火", "水", "木", "金", "土")

    private fun tv(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
        textSize = size; setTextColor(color); if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun round(c: Int, r: Float = 36f, stroke: Int = 0) = GradientDrawable().apply {
        cornerRadius = r; setColor(c); if (stroke != 0) setStroke(3, stroke)
    }
    private fun fmt(ms: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        return "%d/%d（%s） %d:%02d".format(c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
            W[c.get(Calendar.DAY_OF_WEEK) - 1], c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    }
    private fun left(ms: Long): String {
        var s = maxOf(0L, ms / 1000)
        val d = s / 86400; s %= 86400
        val h = s / 3600; val m = s % 3600 / 60
        return (if (d > 0) "${d}日 " else "") + (if (h > 0 || d > 0) "${h}時間 " else "") + "${m}分"
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = bg
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(44, 70, 44, 80); setBackgroundColor(bg) }

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = round(red, 56f); setPadding(48, 44, 48, 44); gravity = Gravity.CENTER
        }
        head.addView(tv(16f, Color.WHITE, true).apply { text = "日時アラーム"; gravity = Gravity.CENTER })
        next = tv(19f).apply { gravity = Gravity.CENTER; setPadding(0, 16, 0, 0) }
        head.addView(next)
        col.addView(head)

        warn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(warn)

        val mic = Button(this).apply {
            text = "🎤 声でセット"; textSize = 22f; isAllCaps = false; setTextColor(Color.WHITE)
            background = round(red, 36f)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 200).apply { setMargins(0, 36, 0, 0) }
            setOnClickListener { listen() }
        }
        col.addView(mic)
        col.addView(tv(13f, mute).apply { text = "例：「明日の朝7時に病院」「12月24日15時半 歯医者」「30分後」「来週の月曜9時 会議」"; setPadding(8, 14, 8, 0) })
        val add = Button(this).apply {
            text = "＋ 日付と時刻を選んで追加"; textSize = 17f; isAllCaps = false; setTextColor(Color.WHITE)
            background = round(card, 36f, Color.rgb(60, 60, 66))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 150).apply { setMargins(0, 28, 0, 0) }
            setOnClickListener { pickDate() }
        }
        col.addView(add)

        val quick = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 20, 0, 0) }
        fun q(t: String, onClick: () -> Unit) = Button(this).apply {
            text = t; textSize = 14f; isAllCaps = false; setTextColor(Color.WHITE); background = round(card, 60f, Color.rgb(60, 60, 66))
            layoutParams = LinearLayout.LayoutParams(0, 120, 1f).apply { setMargins(6, 0, 6, 0) }
            setOnClickListener { onClick() }
        }
        quick.addView(q("10秒後に試す") { addAlarm(System.currentTimeMillis() + 10_000, "テスト") })
        quick.addView(q("明日の同じ時刻") {
            val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_MONTH, 1); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
            askLabel(c.timeInMillis)
        })
        col.addView(quick)

        col.addView(tv(20f, Color.WHITE, true).apply { text = "登録中のアラーム"; setPadding(4, 56, 0, 16) })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        col.addView(tv(13f, mute).apply {
            text = "アプリを閉じても、画面を消しても、スマホを再起動しても鳴ります。音は「アラーム」の音量で鳴るので、マナーモードでも鳴ります。"
            setPadding(4, 40, 4, 0)
        })

        aiBtn = Button(this).apply {
            textSize = 14f; isAllCaps = false; setTextColor(mute); background = round(Color.TRANSPARENT, 24f, Color.rgb(70, 70, 76))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 130).apply { setMargins(0, 36, 0, 0) }
            setOnClickListener { askKey() }
        }
        col.addView(aiBtn); renderAiBtn()

        setContentView(ScrollView(this).apply { setBackgroundColor(bg); addView(col) })
        if (intent?.action == VOICE) listen()

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onResume() {
        super.onResume()
        Store.rescheduleAll(this)
        render(); renderWarn(); ui.post(tick)
    }
    override fun onPause() { super.onPause(); ui.removeCallbacks(tick) }
    override fun onNewIntent(i: Intent?) { super.onNewIntent(i); if (i?.action == VOICE) listen() }
    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        renderWarn()
        if (rc == 8) { if (r.isNotEmpty() && r[0] == PackageManager.PERMISSION_GRANTED) listen() else Toast.makeText(this, "マイクの許可がないと声でセットできません", Toast.LENGTH_LONG).show() }
    }
    override fun onStop() { super.onStop(); stopRec(false) }

    // ---- 声でセット：自分で録音 → OpenAI で聞き取り → AI で日時を読み取る ----
    private var rec: MediaRecorder? = null
    private var recFile: java.io.File? = null
    private var recDlg: AlertDialog? = null
    private var recDone = false

    private fun listen() {
        val key = prefs.getString("key", "") ?: ""
        if (key.isBlank()) { Toast.makeText(this, "先に OpenAI のキーを設定してください", Toast.LENGTH_LONG).show(); askKey(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 8); return }
        if (rec != null) return
        val f = java.io.File(cacheDir, "voice.m4a"); f.delete(); recFile = f; recDone = false
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(16000); r.setAudioEncodingBitRate(32000); r.setAudioChannels(1)
            r.setOutputFile(f.absolutePath); r.prepare(); r.start()
        } catch (e: Exception) { try { r.release() } catch (_: Exception) {}; Toast.makeText(this, "録音を始められませんでした", Toast.LENGTH_LONG).show(); return }
        rec = r
        tone(true)
        val tm = TextView(this).apply { textSize = 34f; gravity = Gravity.CENTER; setPadding(0, 24, 0, 0); setTypeface(typeface, Typeface.BOLD); text = "0秒" }
        val lv = TextView(this).apply { textSize = 26f; gravity = Gravity.CENTER; setPadding(0, 6, 0, 10); text = "🎤" }
        val hint = TextView(this).apply { textSize = 15f; gravity = Gravity.CENTER; setPadding(40, 0, 40, 10)
            text = "例：明日の朝7時に病院／金曜の15時半 歯医者\n\n言い終わったら「✅ 話し終わった」を押してください\n（静かな所なら、黙ると自動でも止まります）" }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(tm); addView(lv); addView(hint) }
        recDlg = AlertDialog.Builder(this).setTitle("🔴 録音中…話してください").setView(box)
            .setPositiveButton("✅ 話し終わった") { _, _ -> stopRec(true) }
            .setNegativeButton("やめる") { _, _ -> stopRec(false) }
            .setOnCancelListener { stopRec(false) }.show()
        // 声の大きさを見て、話し終わり（1.3秒の無音）で自動で止める。最長15秒
        val t0 = System.currentTimeMillis(); var spoke = false; var lastLoud = t0; var peak = 0
        val poll = object : Runnable { override fun run() {
            val rr = rec ?: return
            val a = try { rr.maxAmplitude } catch (e: Exception) { 0 }
            val now = System.currentTimeMillis()
            if (a > peak) peak = a
            val loud = a > maxOf(1500, (peak * 0.25).toInt())
            if (loud) { spoke = true; lastLoud = now }
            lv.text = "🎤 " + "▮".repeat((a / 3000).coerceIn(0, 8))
            tm.text = "${(now - t0) / 1000}秒" + (if (now - t0 > 15000) "（まもなく止まります）" else "")
            if ((spoke && now - lastLoud > 1500) || now - t0 > 20000) { stopRec(true); return }
            ui.postDelayed(this, 100)
        } }
        ui.postDelayed(poll, 300)
    }

    private fun tone(start: Boolean) {
        try { val g = android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 80)
            g.startTone(if (start) android.media.ToneGenerator.TONE_PROP_BEEP else android.media.ToneGenerator.TONE_PROP_ACK, 150)
            ui.postDelayed({ g.release() }, 400) } catch (e: Exception) { }
    }

    private fun stopRec(use: Boolean) {
        if (recDone) return; recDone = true
        val r = rec ?: return; rec = null
        try { r.stop() } catch (e: Exception) { }
        try { r.release() } catch (e: Exception) { }
        try { recDlg?.dismiss() } catch (e: Exception) { }
        recDlg = null
        val f = recFile ?: return
        if (!use) return
        tone(false)
        if (!f.exists() || f.length() < 1500) { failed("", "声が聞こえませんでした。もう一度話してください。"); return }
        val key = prefs.getString("key", "") ?: ""
        val wait = AlertDialog.Builder(this).setMessage("🤖 AIで読み取っています…").setCancelable(false).show()
        Thread {
            var said = ""
            val out = try { said = Ai.transcribe(key, f); if (said.isBlank()) Ai.Out(null, "", "声が聞き取れませんでした。") else Ai.read(key, said) }
                catch (e: Exception) { Ai.Out(null, "", e.message ?: "AIにつながりませんでした") }
            runOnUiThread {
                try { wait.dismiss() } catch (e: Exception) { }
                if (out.at != null) confirm(out.at, out.label, said, out.note)
                else failed(said, out.note.ifBlank { "日時がわかりませんでした。" })
            }
        }.start()
    }

    // 声でセット：確認せずにすぐセットして、結果だけ見せる（聞き違いのときは「取り消す」）
    private fun confirm(at: Long, label: String, said: String, note: String) {
        val a = Store.add(this, at, label)
        render(); renderNext()
        val msg = "名前：" + label.ifBlank { "アラーム" } + "\nあと " + left(at - System.currentTimeMillis()) +
            (if (note.isNotBlank()) "\n\n$note" else "") + "\n\n聞き取り：「$said」"
        AlertDialog.Builder(this).setTitle("✅ " + fmt(at) + " にセットしました").setMessage(msg)
            .setPositiveButton("OK", null)
            .setNegativeButton("取り消す") { _, _ -> Store.remove(this, a.id); render(); renderNext()
                Toast.makeText(this, "取り消しました", Toast.LENGTH_SHORT).show() }
            .setNeutralButton("🎤 言い直す") { _, _ -> Store.remove(this, a.id); render(); renderNext(); listen() }
            .show()
    }

    private fun failed(said: String, why: String) {
        AlertDialog.Builder(this).setTitle("セットできませんでした").setMessage(why + (if (said.isNotBlank()) "\n\n聞き取り：「$said」" else ""))
            .setPositiveButton("言い直す") { _, _ -> listen() }
            .setNeutralButton("手で選ぶ") { _, _ -> pickDate() }
            .setNegativeButton("やめる", null).show()
    }

    private fun renderAiBtn() {
        val has = !(prefs.getString("key", "") ?: "").isBlank()
        aiBtn.text = if (has) "AI（OpenAI）：設定済み ✓　変更する" else "⚠ AI（OpenAI）のキーを設定（声でセットに必要）"
    }

    private fun askKey() {
        val e = EditText(this).apply { hint = "sk-..."; setText(prefs.getString("key", "")); setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        val box = LinearLayout(this).apply { setPadding(56, 20, 56, 0); addView(e, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        AlertDialog.Builder(this).setTitle("OpenAI のキー")
            .setMessage("声でセットは、OpenAI のAIで聞き取りと日時の読み取りをします（1回 約0.2円）。")
            .setView(box)
            .setPositiveButton("保存") { _, _ -> prefs.edit().putString("key", e.text.toString().trim()).apply(); renderAiBtn() }
            .setNegativeButton("やめる", null).show()
    }

    // ---- 追加：日付 → 時刻 → 名前 ----
    private fun pickDate() {
        val c = Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, d ->
            val t = Calendar.getInstance().apply { add(Calendar.MINUTE, 10) }
            TimePickerDialog(this, { _, h, mi ->
                val at = Calendar.getInstance().apply { set(y, m, d, h, mi, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
                if (at <= System.currentTimeMillis()) { Toast.makeText(this, "過去の日時は設定できません", Toast.LENGTH_LONG).show(); return@TimePickerDialog }
                askLabel(at)
            }, t.get(Calendar.HOUR_OF_DAY), t.get(Calendar.MINUTE), true).show()
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).apply {
            datePicker.minDate = System.currentTimeMillis() - 1000
        }.show()
    }

    private fun askLabel(at: Long) {
        val e = EditText(this).apply { hint = "名前（なくてもOK）"; inputType = InputType.TYPE_CLASS_TEXT; setSingleLine() }
        val box = LinearLayout(this).apply { setPadding(56, 20, 56, 0); addView(e, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        AlertDialog.Builder(this).setTitle(fmt(at)).setView(box)
            .setPositiveButton("セット") { _, _ -> addAlarm(at, e.text.toString().trim()) }
            .setNegativeButton("やめる", null).show()
    }

    private fun addAlarm(at: Long, label: String) {
        Store.add(this, at, label)
        Toast.makeText(this, fmt(at) + " にセットしました（あと " + left(at - System.currentTimeMillis()) + "）", Toast.LENGTH_LONG).show()
        render(); renderNext()
    }

    // ---- 表示 ----
    private fun renderNext() {
        val n = Store.all(this).filter { it.state == "on" }.minByOrNull { it.at }
        next.text = if (n == null) "アラームは未登録です"
        else "次：" + n.label.ifBlank { "アラーム" } + "\n" + fmt(n.at) + "\nあと " + left(n.at - System.currentTimeMillis())
    }

    private fun render() {
        list.removeAllViews()
        val all = Store.all(this).sortedWith(compareBy<Alarm>({ if (it.state == "on") 0 else 1 }, { it.at }))
        if (all.isEmpty()) {
            list.addView(tv(15f, mute).apply { text = "まだありません。「＋ アラームを追加」で日付と時刻を選んでください。"; setPadding(8, 8, 8, 8) })
            return
        }
        for (a in all) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = round(if (a.state == "missed") Color.rgb(70, 30, 28) else card, 32f); setPadding(36, 26, 20, 26)
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(0, 0, 0, 18) }
                alpha = if (a.state == "done") 0.5f else 1f
            }
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            t.addView(tv(22f, Color.WHITE, true).apply { text = fmt(a.at) })
            val st = when (a.state) { "missed" -> "見逃し・"; "done" -> "鳴動済み・"; else -> "" }
            t.addView(tv(15f, if (a.state == "missed") Color.rgb(255, 150, 140) else mute).apply { text = st + a.label.ifBlank { "アラーム" } })
            row.addView(t, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(Button(this).apply {
                text = "削除"; textSize = 14f; isAllCaps = false; setTextColor(mute); background = round(Color.TRANSPARENT, 24f, Color.rgb(70, 70, 76))
                layoutParams = LinearLayout.LayoutParams(170, 120)
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity).setMessage(fmt(a.at) + " のアラームを削除しますか？")
                        .setPositiveButton("削除") { _, _ -> Store.remove(this@MainActivity, a.id); render(); renderNext() }
                        .setNegativeButton("やめる", null).show()
                }
            })
            list.addView(row)
        }
        if (all.any { it.state != "on" }) {
            list.addView(Button(this).apply {
                text = "終わったアラームを消す"; textSize = 14f; isAllCaps = false; setTextColor(mute); setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener { Store.save(this@MainActivity, Store.all(this@MainActivity).filter { it.state == "on" }); render() }
            })
        }
    }

    // ---- 確実に鳴らすための設定（足りないものだけ出す） ----
    private fun renderWarn() {
        warn.removeAllViews()
        fun w(msg: String, btn: String, go: () -> Unit) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = round(Color.rgb(60, 45, 20), 32f); setPadding(36, 28, 36, 20)
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(0, 28, 0, 0) }
            }
            box.addView(tv(15f, Color.rgb(255, 220, 160)).apply { text = msg })
            box.addView(Button(this).apply {
                text = btn; isAllCaps = false; textSize = 15f; setTextColor(Color.WHITE); background = round(Color.rgb(120, 85, 30), 24f)
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, 110).apply { setMargins(0, 14, 0, 0) }
                setOnClickListener { try { go() } catch (e: Exception) { openAppSettings() } }
            })
            warn.addView(box)
        }
        val nm = getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled())
            w("通知がオフです。オンにしないと、鳴ったときの画面が出ません。", "通知をオンにする") {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
        if (!Store.canExact(this))
            w("「アラームとリマインダー」の許可がありません。時刻ぴったりに鳴らすために許可してください。", "許可する") {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            }
        if (Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent())
            w("「全画面通知」の許可がありません。ロック中に鳴ったとき、画面いっぱいに出すために許可してください。", "許可する") {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
            }
        if (!Settings.canDrawOverlays(this))
            w("「他のアプリの上に表示」の許可がありません。スマホを使っている最中に鳴ったとき、画面の上に「止める」の帯を出すために許可してください。", "許可する") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        val pm = getSystemService(PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(packageName))
            w("電池の最適化の対象になっています。長く使わないとスマホがアプリを止めることがあるので、「制限なし」にしておくと安心です。", "制限なしにする") {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }
}
