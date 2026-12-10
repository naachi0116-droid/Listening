package com.naachi.datealarm

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 鳴っているときの画面（ロック中でも出る） */
class RingActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private val watch = object : Runnable {
        override fun run() {
            if (RingService.ringingId < 0) { finish(); return }
            ui.postDelayed(this, 500)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setShowWhenLocked(true); setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val red = Color.rgb(216, 52, 43)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(red); setPadding(60, 60, 60, 60)
        }
        col.addView(TextView(this).apply { text = "⏰"; textSize = 72f; gravity = Gravity.CENTER })
        col.addView(TextView(this).apply {
            text = SimpleDateFormat("H:mm", Locale.JAPAN).format(Date(RingService.ringingAt))
            textSize = 84f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        })
        col.addView(TextView(this).apply {
            text = RingService.ringingLabel.ifBlank { "アラームの時間です" }
            textSize = 26f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setTypeface(typeface, Typeface.BOLD); setPadding(0, 20, 0, 80)
        })
        fun btn(t: String, fill: Boolean, act: String) = Button(this).apply {
            text = t; textSize = 22f; isAllCaps = false
            setTextColor(if (fill) red else Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = 40f; setColor(if (fill) Color.WHITE else Color.TRANSPARENT); setStroke(5, Color.WHITE)
            }
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 190).apply { setMargins(0, 0, 0, 36) }
            setOnClickListener {
                startService(Intent(this@RingActivity, RingService::class.java).setAction(act))
                finish()
            }
        }
        col.addView(btn("止める", true, RingService.STOP))
        col.addView(btn("5分後にもう一度", false, RingService.SNOOZE))
        setContentView(col, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    override fun onResume() { super.onResume(); ui.post(watch) }
    override fun onPause() { super.onPause(); ui.removeCallbacks(watch) }

    // 戻るボタンでは消さない（止め忘れ防止）
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { }
}
