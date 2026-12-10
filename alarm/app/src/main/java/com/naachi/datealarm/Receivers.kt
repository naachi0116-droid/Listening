package com.naachi.datealarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 時刻になったら呼ばれる。鳴らすのは RingService */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getLongExtra("id", -1)
        if (id < 0) return
        val i = Intent(ctx, RingService::class.java).putExtra("id", id)
        try { ctx.startForegroundService(i) } catch (e: Exception) { }
    }
}

/** 電源を入れ直したとき・時刻を変えたとき・アプリを更新したときに、アラームを登録し直す */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Store.rescheduleAll(ctx)
    }
}
