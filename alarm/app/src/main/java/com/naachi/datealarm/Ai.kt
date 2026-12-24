package com.naachi.datealarm

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 声でセット：OpenAI で聞き取り（gpt-4o-mini-transcribe）→ 日時の読み取り（1回あたり約0.2円） */
object Ai {
    data class Out(val at: Long?, val label: String, val note: String)

    /** 録音したファイル（m4a）を文字にする */
    fun transcribe(key: String, f: java.io.File): String {
        val b = "----alarm" + System.currentTimeMillis()
        val c = URL("https://api.openai.com/v1/audio/transcriptions").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 10000; c.readTimeout = 30000; c.doOutput = true
        c.setRequestProperty("Authorization", "Bearer $key")
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$b")
        c.outputStream.use { o ->
            fun field(n: String, v: String) { o.write("--$b\r\nContent-Disposition: form-data; name=\"$n\"\r\n\r\n$v\r\n".toByteArray()) }
            field("model", "gpt-4o-mini-transcribe")
            field("language", "ja")
            field("prompt", "アラームの日時と用件。例：明日の朝7時に病院、12月24日15時半 歯医者、来週の月曜9時 会議、30分後")
            o.write("--$b\r\nContent-Disposition: form-data; name=\"file\"; filename=\"voice.m4a\"\r\nContent-Type: audio/mp4\r\n\r\n".toByteArray())
            f.inputStream().use { it.copyTo(o) }
            o.write("\r\n--$b--\r\n".toByteArray())
        }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.readBytes()?.let { String(it) } ?: ""
        if (code !in 200..299) throw RuntimeException(if (code == 401) "AIのキーが正しくありません" else "聞き取りエラー $code")
        return JSONObject(txt).optString("text", "").trim()
    }

    fun read(key: String, said: String, now: Long = System.currentTimeMillis()): Out {
        val nowS = SimpleDateFormat("yyyy-MM-dd HH:mm (EEEE)", Locale.JAPAN).format(Date(now))
        val sys = "あなたはアラームアプリの入力係です。ユーザーが話した日本語から、アラームを鳴らす日時と名前を取り出します。" +
            "現在は $nowS です（端末の現地時刻）。" +
            "JSONだけで答える：{\"ok\":true,\"datetime\":\"YYYY-MM-DD HH:mm\",\"label\":\"名前（日時の言葉は除く。なければ空）\"}。" +
            "時刻が言われていなければ、内容から自然な時刻を選ぶ（朝なら7:00、昼なら12:00、夕方なら18:00、夜なら20:00、何もなければ9:00）。" +
            "午前・午後があいまいなら、これから来る一番近い時刻にする。過去の日時にはしない。" +
            "「毎日」「毎週」などくり返しは、次の1回の日時を入れ、noteに「くり返しはできないので次の1回だけセットします」と書く。" +
            "文字起こしなので、周りの人の声や関係ない言葉、言い直しが混ざっていることがある。アラームの日時と用件に関係する部分だけを使い、言い直した場合は最後に言った方を使う。" +
            "日時がまったくわからないときだけ {\"ok\":false,\"note\":\"何が足りないかを短く\"}。"
        val body = JSONObject()
            .put("model", "gpt-4.1-mini")
            .put("temperature", 0)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("messages", org.json.JSONArray()
                .put(JSONObject().put("role", "system").put("content", sys))
                .put(JSONObject().put("role", "user").put("content", said)))
        val c = URL("https://api.openai.com/v1/chat/completions").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 10000; c.readTimeout = 20000; c.doOutput = true
        c.setRequestProperty("Authorization", "Bearer $key")
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.readBytes()?.let { String(it) } ?: ""
        if (code !in 200..299) throw RuntimeException(if (code == 401) "AIのキーが正しくありません" else "AIエラー $code")
        val content = JSONObject(txt).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        val o = JSONObject(content)
        val note = o.optString("note", "")
        if (!o.optBoolean("ok", false)) return Out(null, "", note)
        val at = try { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse(o.getString("datetime"))?.time } catch (e: Exception) { null }
        return Out(if (at != null && at > now) at else null, o.optString("label", "").take(40), note)
    }
}
