package com.naachi.eigolog;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;

/** 端末内の保存（設定・進行中の回・未送信の記録・検証ログ）と、シートとの通信 */
final class Store {
    static SharedPreferences p(Context c) { return c.getSharedPreferences("eigolog", Context.MODE_PRIVATE); }
    static String fmt(String pattern, long t) {
        SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.JAPAN);
        f.setTimeZone(TimeZone.getTimeZone("Europe/Amsterdam"));
        return f.format(new Date(t));
    }
    static synchronized void log(Context c, String s) {
        String all = fmt("MM-dd HH:mm:ss", System.currentTimeMillis()) + "  " + s + "\n" + p(c).getString("log", "");
        p(c).edit().putString("log", all.length() > 12000 ? all.substring(0, 12000) : all).commit();
    }
    static JSONObject call(Context c, JSONObject body) throws Exception {
        String url = p(c).getString("url", "");
        if (!url.startsWith("https://script.google.com/")) throw new Exception("Apps Script の URL が未設定です");
        body.put("token", p(c).getString("token", ""));
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        try {
            h.setConnectTimeout(15000); h.setReadTimeout(45000);
            h.setRequestMethod("POST"); h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/json");
            h.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8));
            if (h.getResponseCode() != 200) throw new Exception("通信エラー " + h.getResponseCode());
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            try (InputStream in = h.getInputStream()) { while ((n = in.read(buf)) > 0) o.write(buf, 0, n); }
            JSONObject r = new JSONObject(o.toString("UTF-8"));
            if (!r.optBoolean("ok")) throw new Exception(r.optString("error", "シート側のエラー"));
            return r;
        } finally { h.disconnect(); }
    }
    /** 同じ id の記録は上書き。送信できるまで端末に残す */
    static synchronized void enqueue(Context c, JSONObject s) throws Exception {
        JSONObject q = new JSONObject(p(c).getString("queue", "{}"));
        q.put(s.getString("id"), s);
        p(c).edit().putString("queue", q.toString()).commit();
    }
    static int pending(Context c) {
        try { return new JSONObject(p(c).getString("queue", "{}")).length(); } catch (Exception e) { return -1; }
    }
    static boolean online(Context c) { return !p(c).getString("url", "").isEmpty(); }
    static JSONObject last(Context c) {
        try { String s = p(c).getString("last", ""); return s.isEmpty() ? null : new JSONObject(s); } catch (Exception e) { return null; }
    }
    /** 端末内の情報だけで決める「次の番号」。シートに接続できたときは status の値で上書きされる */
    static int next(Context c) { return p(c).getInt("next", 1); }

    /** 問題の取得。接続できないときは端末に保存した登録文を使う */
    static java.util.List<Problems.Item> items(Context c, int from, int count) throws Exception {
        if (online(c)) try {
            JSONArray a = call(c, new JSONObject().put("action", "problems").put("from", from).put("count", count)).getJSONArray("items");
            java.util.List<Problems.Item> l = new java.util.ArrayList<>();
            for (int i = 0; i < a.length(); i++) { JSONObject o = a.getJSONObject(i); l.add(new Problems.Item(o.getInt("no"), o.getString("ja"), o.getString("en"))); }
            return l;
        } catch (Exception e) { if (!p(c).contains("items")) throw e; log(c, "シートに接続できず、端末内の登録文を使用: " + e.getMessage()); }
        if (!p(c).contains("items")) throw new Exception("設定から登録文ファイルを読み込んでください");
        JSONArray a = new JSONArray(p(c).getString("items", "[]"));
        java.util.List<Problems.Item> l = new java.util.ArrayList<>();
        for (int i = 0; i < a.length() && l.size() < count; i++) {
            JSONArray r = a.getJSONArray(i);
            if (r.getInt(0) >= from) l.add(new Problems.Item(r.getInt(0), r.getString(1), r.getString(2)));
        }
        return l;
    }
    /** 登録文ファイル {"token","next","items":[[番号,日本語,英文],…]} を取り込む。壊れたファイルなら何も変えない */
    static int load(Context c, String json) throws Exception {
        JSONObject o = new JSONObject(json); JSONArray a = o.getJSONArray("items"); int prev = 0;
        if (a.length() == 0) throw new Exception("登録文がありません");
        for (int i = 0; i < a.length(); i++) {
            JSONArray r = a.getJSONArray(i); int n = r.getInt(0);
            if (n <= prev || r.getString(1).trim().isEmpty() || r.getString(2).trim().isEmpty()) throw new Exception(n + "番の内容に問題があります");
            prev = n;
        }
        SharedPreferences.Editor e = p(c).edit().putString("items", a.toString());
        if (o.has("token")) e.putString("token", o.getString("token"));
        if (!p(c).contains("next")) e.putInt("next", o.getInt("next"));
        e.commit(); return a.length();
    }
    /** 最後に完了した番号を1つ動かす。学習中なら進行中の回、終了後なら直前の回が対象 */
    static synchronized String shiftEndNo(Context c, int d) {
        try {
            JSONObject a = active(c);
            if (a != null) {
                int from = a.getInt("from"), cur = a.optInt("done", 0);
                a.put("done", cur == 0 ? (d > 0 ? from : 0) : Math.max(from, cur + d)); setActive(c, a);
                return a.getInt("done") + "番";
            }
            JSONObject s = last(c); if (s == null) return "対象なし";
            Object e = s.opt("endNo"); int from = s.getInt("startNo");
            if (!(e instanceof Integer) && d < 0) return "未入力のまま";
            return WatchService.setEndNo(c, "" + (e instanceof Integer ? Math.max(from, (Integer) e + d) : from));
        } catch (Exception e) { return "変更できません"; }
    }
    private static final Object SYNC = new Object();
    /** 通信は呼び出し側のスレッドで行う。全部送れたら true */
    static boolean flush(Context c) {
        if (!online(c)) return false;
        synchronized (SYNC) {
            try {
                JSONObject q; synchronized (Store.class) { q = new JSONObject(p(c).getString("queue", "{}")); }
                JSONArray ids = q.names();
                for (int i = 0; ids != null && i < ids.length(); i++) {
                    String id = ids.getString(i); String sent = q.getJSONObject(id).toString();
                    JSONObject r = call(c, new JSONObject().put("action", "save").put("session", new JSONObject(sent)));
                    synchronized (Store.class) {
                        JSONObject now = new JSONObject(p(c).getString("queue", "{}"));
                        // 送信中に終了番号が追記されていたら消さず、次に送る
                        if (now.has(id) && now.getJSONObject(id).toString().equals(sent)) now.remove(id);
                        p(c).edit().putString("queue", now.toString()).commit();
                    }
                    log(c, "シートに保存済み（" + r.optString("target") + " " + r.optInt("row") + "行目）");
                }
                return pending(c) == 0;
            } catch (Exception e) { log(c, "未送信のまま端末に保管: " + e.getMessage()); return false; }
        }
    }
    static JSONObject active(Context c) {
        try { String s = p(c).getString("active", ""); return s.isEmpty() ? null : new JSONObject(s); } catch (Exception e) { return null; }
    }
    static void setActive(Context c, JSONObject a) { p(c).edit().putString("active", a == null ? "" : a.toString()).commit(); }

    /** 進行中の回を確定して送信待ちに入れる。estimated のときは終了時刻を空欄にし、最終確認時刻までの分数だけ残す */
    static JSONObject finish(Context c, JSONObject a, long end, boolean estimated, String how) throws Exception {
        long st = a.getLong("start");
        JSONObject s = new JSONObject().put("id", a.getString("id"))
            .put("date", fmt("yyyy-MM-dd", st)).put("start", fmt("HH:mm", st))
            .put("end", estimated ? "" : fmt("HH:mm", end)).put("minutes", Tracker.minutes(st, end))
            .put("startNo", a.getInt("from")).put("endNo", a.optInt("done") > 0 ? (Object) a.getInt("done") : "")
            .put("note", how + (estimated ? "（推定。最後に確認できた時刻 " + fmt("HH:mm", end) + "）" : ""));
        enqueue(c, s); setActive(c, null);
        p(c).edit().putString("last", s.toString()).commit();
        if (a.optInt("done") > 0) p(c).edit().putInt("next", a.getInt("done") + 1).commit();
        return s;
    }
}
