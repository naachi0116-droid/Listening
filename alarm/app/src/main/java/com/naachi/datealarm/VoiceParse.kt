package com.naachi.datealarm

import java.util.Calendar

/**
 * 話した日本語から日時と名前を取り出す（端末の中だけで、すぐ終わる）。
 * 例：「明日の朝7時に病院」「12月24日15時半 歯医者」「30分後」「来週の月曜9時 会議」「金曜の夜8時」
 * わからないときは null（そのときだけ AI に聞く）
 */
object VoiceParse {
    data class Result(val at: Long, val label: String)

    private val KN = mapOf('〇' to 0, '零' to 0, '一' to 1, '二' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
    private val WD = mapOf('日' to Calendar.SUNDAY, '月' to Calendar.MONDAY, '火' to Calendar.TUESDAY, '水' to Calendar.WEDNESDAY,
        '木' to Calendar.THURSDAY, '金' to Calendar.FRIDAY, '土' to Calendar.SATURDAY)

    /** 全角数字・漢数字（〜九十九）を半角に */
    fun normalize(s0: String): String {
        var s = s0.map { c -> if (c in '０'..'９') ('0' + (c - '０')) else if (c == '：') ':' else if (c == '　') ' ' else c }.joinToString("")
        s = Regex("[〇零一二三四五六七八九十]+").replace(s) { m ->
            val t = m.value
            if (!t.contains('十')) t.map { KN[it] ?: 0 }.joinToString("")
            else {
                val i = t.indexOf('十')
                val tens = if (i == 0) 1 else KN[t[i - 1]] ?: 1
                val ones = if (i == t.length - 1) 0 else KN[t[i + 1]] ?: 0
                (tens * 10 + ones).toString()
            }
        }
        return s
    }

    fun parse(text: String, now: Long = System.currentTimeMillis()): Result? {
        // 「毎朝」「毎週」などくり返しは、ここでは扱わない（AI に任せる）
        if (text.contains("毎")) return null
        var s = normalize(text)
        val cal = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        fun cut(r: Regex): MatchResult? { val m = r.find(s) ?: return null; s = s.substring(0, m.range.first) + " " + s.substring(m.range.last + 1); return m }

        // 1) 「30分後」「2時間後」「1時間半後」「3日後」：今からの時間
        cut(Regex("(\\d+)\\s*時間\\s*(?:(\\d+)\\s*分|(半))?\\s*後"))?.let { m ->
            val min = m.groupValues[1].toInt() * 60 + (m.groupValues[2].toIntOrNull() ?: 0) + (if (m.groupValues[3].isNotEmpty()) 30 else 0)
            return Result(now + min * 60_000L, label(s))
        }
        cut(Regex("(\\d+)\\s*分\\s*後"))?.let { m -> return Result(now + m.groupValues[1].toInt() * 60_000L, label(s)) }

        // 2) 日付
        var dateSet = false
        var night = false
        val day = cal.clone() as Calendar
        fun md(m: Int, d: Int) {
            day.set(Calendar.MONTH, m - 1); day.set(Calendar.DAY_OF_MONTH, d)
            val today = (cal.clone() as Calendar).apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0) }
            if (day.before(today)) day.add(Calendar.YEAR, 1)
            dateSet = true
        }
        when {
            cut(Regex("(しあさって|明々後日|明明後日)")) != null -> { day.add(Calendar.DAY_OF_MONTH, 3); dateSet = true }
            cut(Regex("(あさって|明後日)")) != null -> { day.add(Calendar.DAY_OF_MONTH, 2); dateSet = true }
            cut(Regex("(明日|あした|あす)")) != null -> { day.add(Calendar.DAY_OF_MONTH, 1); dateSet = true }
            cut(Regex("(今夜|今晩)")) != null -> { dateSet = true; night = true }
            cut(Regex("(今日|きょう)")) != null -> { dateSet = true }
            else -> {
                val a = cut(Regex("(\\d+)\\s*日\\s*後"))
                val w = if (a == null) cut(Regex("(\\d+)\\s*週間\\s*後")) else null
                val mdm = if (a == null && w == null) cut(Regex("(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日")) else null
                val sl = if (a == null && w == null && mdm == null) cut(Regex("(?<![\\d:])(\\d{1,2})\\s*/\\s*(\\d{1,2})(?![\\d:])")) else null
                val wk = if (a == null && w == null && mdm == null && sl == null) cut(Regex("(再来週|来週|今週)?\\s*の?\\s*([日月火水木金土])\\s*曜(日)?")) else null
                val dd = if (a == null && w == null && mdm == null && sl == null && wk == null) cut(Regex("(?<!\\d)(\\d{1,2})\\s*日(?!\\s*後)")) else null
                when {
                    a != null -> { day.add(Calendar.DAY_OF_MONTH, a.groupValues[1].toInt()); dateSet = true }
                    w != null -> { day.add(Calendar.DAY_OF_MONTH, 7 * w.groupValues[1].toInt()); dateSet = true }
                    mdm != null -> md(mdm.groupValues[1].toInt(), mdm.groupValues[2].toInt())
                    sl != null -> md(sl.groupValues[1].toInt(), sl.groupValues[2].toInt())
                    wk != null -> {
                        val target = WD[wk.groupValues[2][0]]!!
                        val cur = day.get(Calendar.DAY_OF_WEEK)
                        val toMon = (Calendar.MONDAY - cur + 7) % 7   // 次の月曜まで（今日が月曜なら0）
                        when (wk.groupValues[1]) {
                            "来週", "再来週" -> {
                                // 来週＝次の月曜から始まる週
                                day.add(Calendar.DAY_OF_MONTH, if (toMon == 0) 7 else toMon)
                                if (wk.groupValues[1] == "再来週") day.add(Calendar.DAY_OF_MONTH, 7)
                                day.add(Calendar.DAY_OF_MONTH, (target - Calendar.MONDAY + 7) % 7)
                            }
                            else -> day.add(Calendar.DAY_OF_MONTH, (target - cur + 7) % 7)
                        }
                        dateSet = true
                    }
                    dd != null -> {
                        val d = dd.groupValues[1].toInt()
                        if (d < cal.get(Calendar.DAY_OF_MONTH)) day.add(Calendar.MONTH, 1)
                        day.set(Calendar.DAY_OF_MONTH, d); dateSet = true
                    }
                }
            }
        }

        // 3) 時刻
        var pm: Boolean? = if (night) true else null
        cut(Regex("(午後|夕方|夜|晩|PM|pm|ＰＭ)"))?.let { pm = true }
        if (pm == null) cut(Regex("(午前|朝|AM|am)"))?.let { pm = false }
        if (cut(Regex("(正午|お?昼の?12時)")) != null) { pm = null; return finish(cal, day, dateSet, 12, 0, null, s, now) }
        if (pm == null && cut(Regex("(お?昼)")) != null) pm = true
        var h = -1; var mi = 0
        val hm = cut(Regex("(\\d{1,2})\\s*[:時]\\s*(?:(\\d{1,2})\\s*分?|(半))?"))
        if (hm != null) {
            h = hm.groupValues[1].toInt()
            mi = hm.groupValues[2].toIntOrNull() ?: (if (hm.groupValues[3].isNotEmpty()) 30 else 0)
        }
        if (h < 0 || h > 24 || mi > 59) return null
        return finish(cal, day, dateSet, h, mi, pm, s, now)
    }

    private fun finish(cal: Calendar, day: Calendar, dateSet: Boolean, h0: Int, mi: Int, pm: Boolean?, rest: String, now: Long): Result? {
        var h = h0
        if (pm == true && h < 12) h += 12
        if (pm == false && h == 12) h = 0
        if (h == 24) h = 0
        val c = day.clone() as Calendar
        c.set(Calendar.HOUR_OF_DAY, h); c.set(Calendar.MINUTE, mi)
        if (!dateSet) {
            // 日付なし：これから来る一番近い時刻（午前・午後を言わなければ、3時→15時が先ならそちら）
            if (pm == null && h in 1..11) {
                val p = (c.clone() as Calendar).apply { set(Calendar.HOUR_OF_DAY, h + 12) }
                if (c.timeInMillis <= now && p.timeInMillis > now) c.set(Calendar.HOUR_OF_DAY, h + 12)
            }
            while (c.timeInMillis <= now) c.add(Calendar.DAY_OF_MONTH, 1)
        }
        if (c.timeInMillis <= now) return null
        return Result(c.timeInMillis, label(rest))
    }

    /** 日時を取ったあとの残りを名前にする */
    fun label(rest: String): String {
        var s = rest
        for (w in listOf("アラームを", "アラーム", "タイマー", "セットして", "セット", "鳴らして", "起こして", "教えて", "お願いします", "お願い", "ください", "下さい", "リマインド", "して"))
            s = s.replace(w, " ")
        s = s.replace(Regex("\\s+"), " ").trim()
        // 前後に残った「の・に・で・を・は・、」を外す
        var prev = ""
        while (prev != s) {
            prev = s
            s = s.trim().trim('の', 'に', 'で', 'を', 'は', 'が', 'と', 'へ', '、', '。', ',', '.', ' ', '　')
            s = s.removePrefix("に ").removeSuffix(" に")
        }
        s = s.replace(Regex("\\s*[のにで]\\s+"), " ").replace(Regex("\\s+"), " ").trim()
        return s.take(40)
    }
}
