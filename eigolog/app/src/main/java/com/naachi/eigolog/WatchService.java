package com.naachi.eigolog;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import java.util.List;
import org.json.JSONObject;

/** 端末のマイク使用状況だけを見て、音声会話の開始・終了を記録する。録音はしない */
public class WatchService extends Service {
    static final long GRACE = 3 * 60_000L, WAIT = 15 * 60_000L;
    static volatile boolean running = false;
    static volatile int runningFrom = 0;
    static void start(Context c, int from) { c.startForegroundService(new Intent(c, WatchService.class).setAction("watch").putExtra("from", from)); }
    private final Handler h = new Handler(Looper.getMainLooper());
    private AudioManager am;
    private Tracker t;
    private MicFilter mf;
    private PowerManager.WakeLock wake;
    private String lastSeen = "";
    private int from = 0;
    private long beat = 0;

    private final AudioManager.AudioRecordingCallback cb = new AudioManager.AudioRecordingCallback() {
        @Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> l) { check(l); }
    };
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (t == null) return;
            check(am.getActiveRecordingConfigurations());
            if (t != null) h.postDelayed(this, 15_000);
        }
    };

    private Done dn; private int looks = 0;
    /** 計測中は4秒ごとに ChatGPT の画面を見て、完了した番号を控える */
    private final Runnable eye = new Runnable() { @Override public void run() { if (t == null) return; number(); h.postDelayed(this, 4000); } };
    private void number() {
        List<String> x = GptHelper.texts(); if (x == null || dn == null) return;
        JSONObject a = Store.active(this);
        if (a == null) { dn.before(x); return; }
        looks++; int n = dn.read(x), to = dn.move(x);
        if (to > 0 && !moving) move(to, x);
        if (n == 0 || a.optBoolean("hand") || a.optInt("done") == n) return;
        try { Store.setActive(this, a.put("done", n).put("by", "アプリがChatGPTの画面から確認")); CarService.refresh(); } catch (Exception e) { Store.log(this, "番号の控えエラー: " + e); }
    }

    private boolean moving = false;
    /** 「50番をやりたい」と言われたときと、渡した問題が終わったとき。今の回を記録し、新しい問題を渡して音声会話を始め直す */
    private void move(int no, List<String> seen) {
        if (sp != null) return;
        moving = true; Store.log(this, no + "番からに切り替えます"); final Tracker mine = t;
        if (getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) { stay(seen, "スマホがロック中なので切り替えられません"); return; }
        new Thread(() -> {
            try {
                List<Problems.Item> l = Store.items(this, no, Store.p(this).getInt("count", 30));
                List<String> bad = Problems.errors(l, no); if (!bad.isEmpty()) throw new Exception(bad.get(0));
                h.postDelayed(() -> { // ChatGPT が言い終わるのを待ってから閉じる
                    if (t != mine) { moving = false; return; }
                    if (!GptHelper.endVoice()) { Store.log(this, "音声会話を閉じるボタンが見つかりません。画面のボタン名: " + GptHelper.buttons()); CarService.say("音声を閉じると切り替わります"); show("ChatGPTの音声を閉じると、" + no + "番に切り替わります"); }
                    turn(mine, l, seen, System.currentTimeMillis() + 60_000);
                }, 3500);
            } catch (Exception e) { h.post(() -> stay(seen, "切り替えできません：" + e.getMessage())); }
        }).start();
    }
    private void stay(List<String> seen, String why) {
        moving = false; Store.log(this, why); CarService.say(why); if (t == null) return;
        show(why); List<String> now = GptHelper.texts(); dn.before(seen); if (now != null) dn.before(now); // 同じ言葉で何度も試さない
    }
    private void turn(Tracker mine, List<Problems.Item> l, List<String> seen, long limit) {
        if (t != mine) { moving = false; return; }
        check(am.getActiveRecordingConfigurations());
        if (t != mine) { moving = false; return; }
        if (t.state != Tracker.State.PAUSED) {
            if (System.currentTimeMillis() > limit) stay(seen, "音声会話が続いているので、切り替えをやめました"); else h.postDelayed(() -> turn(mine, l, seen, limit), 1000);
            return;
        }
        try {
            record(t.stopAt, "番号の切り替えで区切り");
            from = l.get(0).no; int to = l.get(l.size() - 1).no; Store.p(this).edit().putInt("to", to).commit();
            t = new Tracker(System.currentTimeMillis(), GRACE, WAIT); mf = new MicFilter(); dn = new Done(from, to); looks = 0; runningFrom = from;
            show(from + "番から始め直しています"); CarStart.open(this, from, Problems.prompt(l, false)); CarService.refresh();
        } catch (Exception e) { Store.log(this, "切り替えエラー: " + e); }
        moving = false;
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null || i.getAction() == null ? "" : i.getAction();
        if (a.equals("answer")) { answer(i); return START_NOT_STICKY; }
        if (a.equals("speech")) { speech(); return START_NOT_STICKY; }
        if (a.equals("stop")) { manualStop(); return START_NOT_STICKY; }
        if (!a.equals("watch")) { if (t == null && sp == null) stopSelf(); return START_NOT_STICKY; }
        if (t != null) return START_NOT_STICKY; // 二重起動しない
        from = i.getIntExtra("from", 0);
        am = getSystemService(AudioManager.class);
        front("音声会話の開始を待っています");
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "eigolog:watch");
        wake.acquire(4 * 3600_000L);
        t = new Tracker(System.currentTimeMillis(), GRACE, WAIT); mf = new MicFilter();
        int to = Store.p(this).getInt("to", 0); dn = new Done(from, to >= from ? to : from + 60); looks = 0;
        runningFrom = from; running = true; CarService.refresh();
        Store.log(this, "監視開始（" + from + "番から）");
        am.registerAudioRecordingCallback(cb, h);
        h.post(tick); h.post(eye);
        return START_NOT_STICKY;
    }

    private Speech sp;
    /** スマホの画面から始めたときはマイクも使える種類で常駐し、あとで車のボタンから録音できるようにする */
    private void front(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("watch", "学習の計測中", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel("done", "学習の記録", NotificationManager.IMPORTANCE_DEFAULT));
        int other = Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0;
        boolean mic = checkSelfPermission("android.permission.RECORD_AUDIO") == android.content.pm.PackageManager.PERMISSION_GRANTED;
        try { if (mic && Build.VERSION.SDK_INT >= 30) { startForeground(1, notif(text), other | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE); return; } }
        catch (RuntimeException e) { Store.log(this, "この開始方法では録音できません（計測のみ）"); }
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, notif(text), other); else startForeground(1, notif(text));
    }
    /** 押すたびに、スピーチ録音の開始と終了を切り替える */
    private void speech() {
        if (sp != null && Speech.state != Speech.State.IDLE) { sp.end(); return; }
        if (t == null) front("スピーチの準備中");
        sp = new Speech(this, () -> {
            CarService.refresh();
            if (Speech.state != Speech.State.IDLE) { show("スピーチ: " + Speech.message); return; }
            sp = null; SyncJob.schedule(this); // 録音をドライブへ
            getSystemService(NotificationManager.class).notify(3, new Notification.Builder(this, "done").setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("英語スピーチ").setContentText(Speech.message)
                .setContentIntent(PendingIntent.getActivity(this, 4, new Intent(this, MainActivity.class).setAction("fix"), PendingIntent.FLAG_IMMUTABLE))
                .addAction(new Notification.Action.Builder(null, "ChatGPTで添削", PendingIntent.getActivity(this, 4, new Intent(this, MainActivity.class).setAction("fix"), PendingIntent.FLAG_IMMUTABLE)).build()).build());
            // アプリの画面が前にないとき（車のボタンなど）は、自動送信の許可があればそのまま添削へ
            if (Speech.message.startsWith("保存しました") && !MainActivity.visible && GptHelper.context() != null) Correct.afterSave(GptHelper.context());
            if (t == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); } else show(Store.active(this) == null ? "音声会話の開始を待っています" : "計測中");
        });
        sp.begin(); CarService.refresh();
    }
    private PendingIntent svc(int rc, String action, int flags) {
        return PendingIntent.getService(this, rc, new Intent(this, WatchService.class).setAction(action), flags);
    }
    private Notification notif(String text) {
        return new Notification.Builder(this, "watch").setSmallIcon(android.R.drawable.ic_menu_recent_history)
            .setContentTitle("スピーキング練習").setContentText(text).setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
            .addAction(new Notification.Action.Builder(null, "● スピーチ録音 開始／終了", svc(3, "speech", PendingIntent.FLAG_IMMUTABLE)).build())
            .addAction(new Notification.Action.Builder(null, "■ 学習終了", svc(1, "stop", PendingIntent.FLAG_IMMUTABLE)).build()).build();
    }

    private void check(List<AudioRecordingConfiguration> l) {
        if (t == null) return;
        long now = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder();
        for (AudioRecordingConfiguration c : l) sb.append(c.getClientAudioSource()).append(c.isClientSilenced() ? "(消音) " : " ");
        String seen = "マイク使用[" + sb.toString().trim() + "] 通話モード" + am.getMode();
        if (!seen.equals(lastSeen)) { Store.log(this, seen); lastSeen = seen; }
        // 普通の電話中は学習とみなさない
        java.util.Set<Integer> src = new java.util.HashSet<>();
        if (am.getMode() != AudioManager.MODE_IN_CALL) for (AudioRecordingConfiguration c : l) src.add(c.getClientAudioSource());
        boolean own = Speech.state == Speech.State.RECORDING || Speech.state == Speech.State.SAVING;
        boolean mic = mf.inUse(src, own, now);
        if (!mic && !src.isEmpty()) Store.log(this, "別のマイク使用なので数えない: " + src);
        Tracker.State before = t.state, s = t.update(mic, now);
        try {
            if (before == Tracker.State.WAITING && s == Tracker.State.TALKING) {
                Store.setActive(this, new JSONObject().put("id", Store.fmt("yyyyMMddHHmmss", now)).put("start", now).put("beat", now).put("from", from));
                beat = now; Store.log(this, "会話開始を検知"); show("計測中 " + Store.fmt("HH:mm", now) + " から");
            } else if (before != s && s == Tracker.State.PAUSED) { Store.log(this, "マイク停止。3分以内に再開しなければ終了"); show("会話の終了を確認中");
            } else if (before == Tracker.State.PAUSED && s == Tracker.State.TALKING) { Store.log(this, "再開。同じ回として継続"); show("計測中"); }
            if (s == Tracker.State.TALKING && now - beat >= 60_000) {
                JSONObject a = Store.active(this);
                if (a != null) { Store.setActive(this, a.put("beat", now)); beat = now; }
            }
            if (s == Tracker.State.ENDED) end(t.stopAt, "アプリが会話終了を自動検知");
            if (before != s) CarService.refresh();
            if (s == Tracker.State.EXPIRED) { Store.log(this, "15分以内に音声会話が始まらなかったため、記録せず終了"); close(); }
        } catch (Exception e) { Store.log(this, "エラー: " + e); }
    }
    private void show(String s) { getSystemService(NotificationManager.class).notify(1, notif(s)); }

    private void manualStop() {
        try {
            if (t != null && Store.active(this) != null) end(t.stopAt > 0 ? t.stopAt : System.currentTimeMillis(), "通知のボタンで終了");
            else close();
        } catch (Exception e) { Store.log(this, "エラー: " + e); close(); }
    }
    private void end(long at, String how) throws Exception { number(); record(at, how); close(); }
    private void record(long at, String how) throws Exception {
        JSONObject a = Store.active(this);
        if (a != null) {
            Store.log(this, a.optInt("done") > 0 ? "終了番号 " + a.getInt("done") + "番" : "終了番号は読み取れず（画面を見た回数 " + looks + "）");
            JSONObject s = Store.finish(this, a, at, false, how);
            Store.log(this, how + " " + s.getString("start") + "〜" + s.getString("end") + "（" + s.getLong("minutes") + "分）");
            ask(s);
            SyncJob.schedule(this);
        }
    }
    /** 結果を知らせる。番号は聞かない。違っていたときだけ、ここから直せる */
    private void ask(JSONObject s) throws Exception {
        Notification.Action act = new Notification.Action.Builder(null, "番号を直す", svc(2, "answer", PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
            .addRemoteInput(new RemoteInput.Builder("no").setLabel("例：" + (from + 2)).build()).build();
        getSystemService(NotificationManager.class).notify(2, new Notification.Builder(this, "done")
            .setSmallIcon(android.R.drawable.ic_menu_edit).setContentTitle("学習 " + s.getLong("minutes") + "分を記録しました")
            .setContentText(s.opt("endNo") instanceof Integer ? s.getInt("endNo") + "番まで完了と記録しました" : "番号は読み取れませんでした。次も" + s.getInt("startNo") + "番から始めます").addAction(act)
            .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)).build());
    }
    private void answer(Intent i) {
        Bundle b = RemoteInput.getResultsFromIntent(i);
        String v = b == null || b.getCharSequence("no") == null ? "" : b.getCharSequence("no").toString();
        String msg = setEndNo(this, v);
        getSystemService(NotificationManager.class).notify(2, new Notification.Builder(this, "done")
            .setSmallIcon(android.R.drawable.ic_menu_edit).setContentTitle("スピーキング練習").setContentText(msg).setTimeoutAfter(5000).build());
        if (t == null) stopSelf();
    }
    static String setEndNo(Context c, String v) {
        try {
            int no = Integer.parseInt(v.replaceAll("[^0-9]", ""));
            JSONObject s = new JSONObject(Store.p(c).getString("last", "{}"));
            if (!s.has("id")) return "対象の記録がありません";
            if (no < s.getInt("startNo") - 1 || no > s.getInt("startNo") + 60) return no + "番は開始番号と合いません。アプリで確認してください";
            s.put("endNo", no).put("by", "本人入力"); Store.enqueue(c, s);
            Store.p(c).edit().putString("last", s.toString()).putInt("next", no + 1).commit(); CarService.refresh();
            SyncJob.schedule(c); Store.log(c, "終了番号 " + no + "番を追記");
            return no + "番まで完了、と記録します";
        } catch (Exception e) { return "番号を読み取れませんでした"; }
    }
    private void close() {
        t = null; running = false;
        h.removeCallbacks(tick); h.removeCallbacks(eye);
        if (am != null) am.unregisterAudioRecordingCallback(cb);
        if (wake != null && wake.isHeld()) wake.release();
        if (sp == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); } // 録音中なら、保存が終わるまで止めない
        CarService.refresh();
    }
    @Override public void onDestroy() { if (sp != null) sp.end(); if (t != null) { Store.log(this, "監視が途中で止められました"); close(); } super.onDestroy(); }
}
