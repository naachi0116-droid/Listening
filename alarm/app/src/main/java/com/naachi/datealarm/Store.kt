package com.naachi.datealarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

/** アラーム1件。state は on（待ち）/ done（鳴った）/ missed（鳴らせなかった） */
data class Alarm(val id: Long, val at: Long, val label: String, var state: String = "on")

/** アラームの保存と、端末の AlarmManager への登録 */
object Store {
    private const val PREF = "alarms"

    fun all(ctx: Context): MutableList<Alarm> {
        val s = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("list", "[]") ?: "[]"
        val out = mutableListOf<Alarm>()
        try {
            val a = JSONArray(s)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(Alarm(o.getLong("id"), o.getLong("at"), o.optString("label", ""), o.optString("state", "on")))
            }
        } catch (e: Exception) { }
        return out
    }

    fun save(ctx: Context, list: List<Alarm>) {
        val a = JSONArray()
        for (x in list) a.put(JSONObject().put("id", x.id).put("at", x.at).put("label", x.label).put("state", x.state))
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("list", a.toString()).apply()
    }

    fun find(ctx: Context, id: Long) = all(ctx).firstOrNull { it.id == id }

    fun setState(ctx: Context, id: Long, state: String) {
        val l = all(ctx); l.firstOrNull { it.id == id }?.state = state; save(ctx, l)
    }

    fun add(ctx: Context, at: Long, label: String): Alarm {
        val l = all(ctx)
        var id = System.currentTimeMillis()
        while (l.any { it.id == id }) id++
        val a = Alarm(id, at, label)
        l.add(a); save(ctx, l); schedule(ctx, a)
        return a
    }

    fun remove(ctx: Context, id: Long) {
        cancel(ctx, id); save(ctx, all(ctx).filter { it.id != id })
    }

    private fun code(id: Long) = (id % Int.MAX_VALUE).toInt()

    private fun firePi(ctx: Context, id: Long): PendingIntent =
        PendingIntent.getBroadcast(ctx, code(id), Intent(ctx, AlarmReceiver::class.java).putExtra("id", id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun showPi(ctx: Context): PendingIntent =
        PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    fun canExact(ctx: Context): Boolean {
        val am = ctx.getSystemService(AlarmManager::class.java)
        return Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
    }

    /** 「目覚まし」と同じ扱い（setAlarmClock）で登録する。省電力中でも、アプリを閉じていても鳴る */
    fun schedule(ctx: Context, a: Alarm) {
        if (a.state != "on") return
        val am = ctx.getSystemService(AlarmManager::class.java)
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(a.at, showPi(ctx)), firePi(ctx, a.id))
        } catch (e: SecurityException) {
            // 正確なアラームの許可がないとき（設定から許可してもらう）
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, a.at, firePi(ctx, a.id))
        }
    }

    fun cancel(ctx: Context, id: Long) {
        ctx.getSystemService(AlarmManager::class.java).cancel(firePi(ctx, id))
    }

    /** 再起動・時刻変更・アプリ更新のあとに全部登録し直す。過ぎてしまったものは「見逃し」にする */
    fun rescheduleAll(ctx: Context) {
        val now = System.currentTimeMillis()
        val l = all(ctx)
        for (a in l) {
            if (a.state != "on") continue
            if (a.at < now - 60_000) a.state = "missed" else schedule(ctx, a)
        }
        save(ctx, l)
    }
}
