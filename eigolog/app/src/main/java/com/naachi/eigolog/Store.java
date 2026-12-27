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
        if (!p(c).contains("items")) throw new Exception("先に登録文データを読み込んでください");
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
        if (o.optString("url").startsWith("https://script.google.com/macros/s/")) e.putString("url", o.getString("url"));
        if (!p(c).contains("next")) e.putInt("next", o.getInt("next"));
        e.commit(); return a.length();
    }
    /** 最後に完了した番号を1つ動かす。学習中なら進行中の回、終了後なら直前の回が対象 */
    static synchronized String shiftEndNo(Context c, int d) {
        try {
            JSONObject a = active(c);
            if (a != null) {
                int from = a.getInt("from"), cur = a.optInt("done", 0);
                a.put("done", cur == 0 ? (d > 0 ? from : 0) : Math.max(from, cur + d)).put("hand", true).put("by", "本人入力"); setActive(c, a);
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
    /** まだドライブに送っていない録音の名前（古い順） */
    static java.util.List<String[]> unsent(Context c) {
        java.util.Set<String> done = p(c).getStringSet("sent", new java.util.HashSet<>());
        java.util.List<String[]> l = new java.util.ArrayList<>();
        for (String[] x : Speech.list(c)) if (!done.contains(x[0])) l.add(0, x);
        return l;
    }
    /** 録音をドライブへ送る。スマホの元ファイルは消さない。全部送れたら true */
    static boolean upload(Context c) {
        if (!online(c)) return false;
        synchronized (UP) {
            for (String[] x : unsent(c)) try {
                String name = "英語スピーチ_" + x[0] + ".wav"; android.net.Uri u = android.net.Uri.parse(x[1]); long size;
                try (android.os.ParcelFileDescriptor d = c.getContentResolver().openFileDescriptor(u, "r")) { size = d.getStatSize(); }
                if (size > 34_000_000) throw new Exception("録音が大きすぎます");
                String head = new JSONObject().put("token", p(c).getString("token", "")).put("action", "speech").put("name", name).put("size", size).toString();
                byte[] a = (head.substring(0, head.length() - 1) + ",\"data\":\"").getBytes(StandardCharsets.UTF_8), z = "\"}".getBytes(StandardCharsets.UTF_8);
                HttpURLConnection h = (HttpURLConnection) new URL(p(c).getString("url", "")).openConnection();
                String loc;
                try {
                    h.setConnectTimeout(20000); h.setReadTimeout(300000); h.setRequestMethod("POST"); h.setDoOutput(true); h.setInstanceFollowRedirects(false);
                    h.setRequestProperty("Content-Type", "application/json"); h.setFixedLengthStreamingMode(a.length + (size + 2) / 3 * 4 + z.length);
                    try (java.io.OutputStream o = h.getOutputStream(); InputStream in = c.getContentResolver().openInputStream(u)) {
                        o.write(a); byte[] b = new byte[30000]; int n = 0, r;
                        while ((r = in.read(b, n, b.length - n)) > 0) { n += r; if (n == b.length) { o.write(java.util.Base64.getEncoder().encode(b)); n = 0; } }
                        if (n > 0) o.write(java.util.Base64.getEncoder().encode(java.util.Arrays.copyOf(b, n)));
                        o.write(z);
                    }
                    int code = h.getResponseCode(); loc = h.getHeaderField("Location");
                    if (code != 302 || loc == null || !loc.startsWith("https://script.googleusercontent.com/")) throw new Exception("通信エラー " + code);
                } finally { h.disconnect(); }
                HttpURLConnection g = (HttpURLConnection) new URL(loc).openConnection(); String res;
                try { g.setReadTimeout(60000); try (InputStream in = g.getInputStream(); java.util.Scanner sc = new java.util.Scanner(in, "UTF-8").useDelimiter("\\A")) { res = sc.hasNext() ? sc.next() : ""; } } finally { g.disconnect(); }
                JSONObject r = new JSONObject(res); if (!r.optBoolean("ok")) throw new Exception(r.optString("error", "保存できませんでした"));
                java.util.Set<String> done = new java.util.HashSet<>(p(c).getStringSet("sent", new java.util.HashSet<>())); done.add(x[0]);
                p(c).edit().putStringSet("sent", done).commit(); log(c, "ドライブに保存済み: " + name);
            } catch (Exception e) { log(c, "ドライブに未保存。あとで送ります: " + e.getMessage()); return false; }
            return true;
        }
    }
    private static final Object UP = new Object();
    /** ChatGPT に渡した範囲と登録英文を控える。完了した番号を見分けるのに使う */
    static void handed(Context c, java.util.List<Problems.Item> l) {
        JSONObject o = new JSONObject();
        try { for (Problems.Item i : l) o.put("" + i.no, i.en); } catch (Exception e) { }
        p(c).edit().putInt("to", l.get(l.size() - 1).no).putString("handed", o.toString()).commit();
    }
    static Done done(Context c, int from) {
        int to = p(c).getInt("to", 0); Done d = new Done(from, to >= from ? to : from + 60);
        try { JSONObject o = new JSONObject(p(c).getString("handed", "{}")); for (java.util.Iterator<String> k = o.keys(); k.hasNext();) { String n = k.next(); d.answer(Integer.parseInt(n), o.getString(n)); } } catch (Exception e) { }
        return d;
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
            .put("by", a.optString("by", "本人入力")).put("note", how + (estimated ? "（推定。最後に確認できた時刻 " + fmt("HH:mm", end) + "）" : ""));
        enqueue(c, s); setActive(c, null);
        p(c).edit().putString("last", s.toString()).commit();
        if (a.optInt("done") > 0) p(c).edit().putInt("next", Math.max(next(c), a.getInt("done") + 1)).commit(); // 復習では本来の続きを戻さない
        return s;
    }
}
