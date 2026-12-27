package com.naachi.eigolog;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final String GPT = "com.openai.chatgpt";
    private TextView info, log;
    private EditText url, token, start, count, endNo;
    private LinearLayout set;
    private Button go, first, end;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private Button rec, back; private TextView recInfo; private LinearLayout speeches; private android.media.MediaPlayer player; private boolean wasRec; static volatile boolean visible = false;
    private final Runnable recUi = this::showRec;
    private void showRec() {
        ui.removeCallbacks(recUi); boolean busy = Speech.state != Speech.State.IDLE;
        long s = Speech.startedAt > 0 ? (System.currentTimeMillis() - Speech.startedAt) / 1000 : 0;
        rec.setText(busy ? "■ 録音を終了" : "● 1分間スピーチを録音");
        recInfo.setText(Speech.state == Speech.State.RECORDING ? "録音中 " + s / 60 + ":" + String.format("%02d", s % 60) + (s >= 60 ? "　1分たちました" : "") : Speech.message);
        if (busy) back.setVisibility(View.GONE); else if (wasRec) { back.setVisibility(View.VISIBLE); if (speeches.getVisibility() == View.VISIBLE) listSpeeches(); refreshLog(); if (front && Speech.message.startsWith("保存しました")) Correct.afterSave(this); }
        wasRec = busy; if (busy && front) ui.postDelayed(recUi, 500);
    }
    private void quiet() { if (player != null) { player.release(); player = null; } }
    private void listSpeeches() {
        speeches.removeAllViews(); List<String[]> l = Speech.list(this);
        if (l.isEmpty()) text(speeches, "まだありません", 15);
        java.util.Set<String> sent = Store.p(this).getStringSet("sent", new java.util.HashSet<>());
        for (String[] x : l) button(speeches, "▶ " + x[0] + (sent.contains(x[0]) ? "　ドライブ保存済み" : "　スマホのみ"), () -> {
            boolean same = player != null && x[1].equals(speeches.getTag()); quiet(); if (same) return;
            try { speeches.setTag(x[1]); player = new android.media.MediaPlayer(); player.setDataSource(this, Uri.parse(x[1])); player.prepare(); player.start(); }
            catch (Exception e) { quiet(); Toast.makeText(this, "再生できません：" + e.getMessage(), Toast.LENGTH_LONG).show(); }
        });
    }
    private final Runnable watchUi = this::showState;
    /** 登録文データの決まった場所：スマホの「ダウンロード」フォルダ、名前はこれ */
    static final String FILE = "登録文データ.json";
    private Voice voice; private boolean talk, front;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); v.setPadding(40, 90, 40, 60);
        info = text(v, "", 18);
        first = button(v, "登録文データを読み込む\n（ダウンロード ＞ " + FILE + "）", this::pick); first.setMinHeight(200); first.setVisibility(View.GONE);
        start = field(v, "開始番号", "", true); start.setTextSize(30);
        end = button(v, "■ 学習を終了する", () -> { startService(new Intent(this, WatchService.class).setAction("stop")); ui.postDelayed(watchUi, 700); });
        end.setTextSize(22); end.setMinHeight(180); end.setVisibility(View.GONE);
        go = button(v, "▶ ChatGPTで学習開始", this::begin); go.setTextSize(22); go.setMinHeight(220);
        button(v, "🎤 声で操作", () -> { talk = true; talkNow(); });
        rec = button(v, "● 1分間スピーチを録音", () -> {
            Intent i = new Intent(this, WatchService.class).setAction("speech");
            if (checkSelfPermission("android.permission.RECORD_AUDIO") != PackageManager.PERMISSION_GRANTED) { requestPermissions(new String[]{"android.permission.RECORD_AUDIO"}, 1); return; }
            hush(); startForegroundService(i); ui.postDelayed(recUi, 200);
        });
        rec.setMinHeight(180); recInfo = text(v, "", 16);
        back = button(v, "ChatGPTに戻る", () -> { Intent o = getPackageManager().getLaunchIntentForPackage(GPT); if (o != null) startActivity(o); }); back.setVisibility(View.GONE);
        button(v, "ChatGPTで添削（最新の録音）", () -> recInfo.setText(Correct.send(this))).setMinHeight(150);
        button(v, "録音を聞く", () -> { boolean open = speeches.getVisibility() == View.GONE; speeches.setVisibility(open ? View.VISIBLE : View.GONE); if (open) listSpeeches(); });
        speeches = new LinearLayout(this); speeches.setOrientation(LinearLayout.VERTICAL); speeches.setVisibility(View.GONE); v.addView(speeches);
        endNo = field(v, "前回、最後に完了した番号", "", true);
        button(v, "番号を記録", () -> { String m = WatchService.setEndNo(this, endNo.getText().toString()); refreshLog(); start.setText("" + Store.next(this)); info.setText(m); });
        button(v, "設定と検証", () -> set.setVisibility(set.getVisibility() == View.GONE ? View.VISIBLE : View.GONE));
        set = new LinearLayout(this); set.setOrientation(LinearLayout.VERTICAL); set.setVisibility(View.GONE); v.addView(set);
        button(set, "登録文データを読み込み直す", this::pick);
        button(set, "計測だけ始める（問題は送らない）", () -> watch(num(start, 0)));
        CheckBox auto = new CheckBox(this); auto.setText("アプリを開いたら声で操作を始める"); auto.setChecked(Store.p(this).getBoolean("voice", true));
        auto.setOnCheckedChangeListener((x, on) -> Store.p(this).edit().putBoolean("voice", on).commit()); set.addView(auto);
        CheckBox fix = new CheckBox(this); fix.setText("スピーチを録音したら、そのままChatGPTで添削"); fix.setChecked(Correct.auto(this));
        fix.setOnCheckedChangeListener((x, on) -> Store.p(this).edit().putBoolean("autofix", on).commit()); set.addView(fix);
        button(set, "ChatGPTの自動送信を許可する（設定を開く）", () -> startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        count = field(set, "1回に渡す問題数", "" + Store.p(this).getInt("count", 30), true);
        url = field(set, "Apps Script の URL", Store.p(this).getString("url", ""), false);
        token = field(set, "合言葉", Store.p(this).getString("token", ""), false);
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        button(set, "設定を保存", () -> { save(); load(); });
        button(set, "検証ログをコピー", () -> clip(Store.p(this).getString("log", "")));
        log = text(set, "", 12);
        ScrollView s = new ScrollView(this); s.addView(v); setContentView(s);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        List<String> need = new ArrayList<>();
        for (String x : Build.VERSION.SDK_INT >= 33 ? new String[]{"android.permission.POST_NOTIFICATIONS", "android.permission.RECORD_AUDIO"} : new String[]{"android.permission.RECORD_AUDIO"})
            if (checkSelfPermission(x) != PackageManager.PERMISSION_GRANTED) need.add(x);
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 1);
        opened(getIntent());
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); opened(i); }
    /** 起動のしかたに応じて、ファイルの取り込みか、声の操作を始める */
    private void opened(Intent i) {
        Uri u = Intent.ACTION_VIEW.equals(i.getAction()) ? i.getData() : Intent.ACTION_SEND.equals(i.getAction()) ? (Uri) i.getParcelableExtra(Intent.EXTRA_STREAM) : null;
        if (u != null) { read(u); return; }
        if ("fix".equals(i.getAction())) { setIntent(new Intent(this, MainActivity.class)); recInfo.setText(Correct.send(this)); return; }
        talk = Intent.ACTION_MAIN.equals(i.getAction()) && Store.p(this).getBoolean("voice", true);
    }
    /** 計測中かどうかで、画面の案内とボタンを切り替える。画面を開いている間は2秒ごとに更新する */
    private void showState() {
        ui.removeCallbacks(watchUi);
        boolean on = WatchService.running, was = end.getVisibility() == View.VISIBLE;
        end.setVisibility(on ? View.VISIBLE : View.GONE);
        go.setText(on ? "ChatGPTに問題をもう一度送る" : "▶ ChatGPTで学習開始");
        if (on) {
            JSONObject a = Store.active(this);
            if (start.getText().length() == 0) start.setText("" + WatchService.runningFrom);
            info.setText(a == null ? "準備できました。ChatGPTで音声会話を始めてください（まだ計測していません）"
                : "学習時間を計測中（" + Store.fmt("HH:mm", a.optLong("start")) + " から）。音声会話を閉じると自動で終わります");
            if (front) ui.postDelayed(watchUi, 2000);
        } else if (was) { load(); refreshLog(); }
    }
    @Override protected void onPause() { front = false; visible = false; quiet(); ui.removeCallbacks(recUi); ui.removeCallbacks(watchUi); hush(); super.onPause(); }
    private void hush() { if (voice != null) { voice.close(); voice = null; } }

    private void talkNow() {
        if (!talk || !front || WatchService.running) return;
        if (!Store.p(this).contains("items") && !Store.online(this)) return;
        if (checkSelfPermission("android.permission.RECORD_AUDIO") != PackageManager.PERMISSION_GRANTED) return;
        talk = false; hush(); voice = new Voice(this);
        JSONObject last = Store.last(this);
        if (last != null && !(last.opt("endNo") instanceof Integer) && !last.optBoolean("asked")) askDone(last, 0); else askStart(0, "");
    }
    private void askDone(JSONObject last, int tries) {
        voice.ask(tries == 0 ? "前回は、何番まで終わりましたか？" : "番号を、もう一度お願いします。", a -> {
            Talk t = a == null ? new Talk() : Talk.parse(a); int no = t.done > 0 ? t.done : a == null ? -1 : Talk.bare(a);
            if (a != null) Store.log(this, "声の指示: " + a);
            if (no > 0) {
                String m = WatchService.setEndNo(this, "" + no); start.setText("" + Store.next(this)); info.setText(m); refreshLog();
                if (Store.last(this).opt("endNo") instanceof Integer) { askStart(0, no + "番まで記録しました。"); return; }
                if (tries < 2) { voice.say(m, () -> askDone(last, tries + 1)); return; }
            }
            if (t.stop) { bye(); return; }
            if (!t.skip && tries < 2) { askDone(last, tries + 1); return; }
            try { Store.p(this).edit().putString("last", last.put("asked", true).toString()).commit(); } catch (Exception e) { }
            askStart(0, "番号は空欄のままにします。");
        });
    }
    private void askStart(int tries, String before) {
        voice.ask(before + num(start, 1) + "番から始めますか？", a -> {
            Talk t = a == null ? new Talk() : Talk.parse(a);
            if (a != null) Store.log(this, "声の指示: " + a);
            if (t.stop) { bye(); return; }
            if (t.from > 0) start.setText("" + t.from);
            if (t.count > 0) { count.setText("" + Math.min(50, t.count)); save(); }
            if (t.start) { hush(); begin(); return; }
            if (t.from > 0 || t.count > 0) { askStart(0, t.count > 0 ? num(count, 30) + "問、" : ""); return; }
            if (tries < 2) askStart(tries + 1, "聞き取れませんでした。「始めて」か「330番から」のように言ってください。");
            else voice.say("画面のボタンからも始められます。", this::hush);
        });
    }
    private void bye() { voice.say("わかりました。", this::hush); }
    @Override protected void onActivityResult(int q, int r, Intent d) {
        super.onActivityResult(q, r, d);
        if (q != 7 || r != RESULT_OK || d == null || d.getData() == null) return;
        read(d.getData());
    }
    /** 「ダウンロード」フォルダを直接開き、データファイルだけを選べるようにする */
    private void pick() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "application/octet-stream", "text/plain"})
            .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download")), 7);
    }
    private void read(Uri u) {
        try (InputStream in = getContentResolver().openInputStream(u)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            int c = Store.load(this, o.toString("UTF-8"));
            token.setText(Store.p(this).getString("token", "")); url.setText(Store.p(this).getString("url", "")); first.setVisibility(View.GONE); SyncJob.schedule(this); load();
            Toast.makeText(this, c + "問を読み込みました", Toast.LENGTH_LONG).show();
        } catch (Exception e) { Toast.makeText(this, "読み込めません：" + e.getMessage(), Toast.LENGTH_LONG).show(); }
    }
    @Override protected void onResume() {
        super.onResume(); front = true; visible = true; recover(); new Thread(() -> Speech.recover(getApplicationContext())).start(); refreshLog(); showRec();
        showState(); if (WatchService.running) return;
        load(); if (!Store.online(this)) talkNow(); // シート連携時は、番号の取得が済んでから話す
    }
    /** 監視が強制終了していたら、最後に確認できた時刻までを「推定」として残す */
    private void recover() {
        JSONObject a = Store.active(this);
        if (a == null || WatchService.running) return;
        try { Store.finish(this, a, a.getLong("beat"), true, "監視が中断。終了時刻は未確定"); Store.log(this, "中断した回を復元（推定）"); SyncJob.schedule(this); }
        catch (Exception e) { Store.log(this, "復元エラー: " + e); }
    }
    private void load() {
        if (!Store.online(this)) {
            boolean has = Store.p(this).contains("items");
            start.setText("" + Store.next(this)); refreshLog(); first.setVisibility(has ? View.GONE : View.VISIBLE);
            info.setText(has ? "次は " + Store.next(this) + "番から" : "最初に1回だけ、下のボタンを押して「" + FILE + "」を選んでください");
            return;
        }
        info.setText("前回の続きを確認中…"); go.setEnabled(false);
        new Thread(() -> {
            Store.flush(this); if (!Store.unsent(this).isEmpty()) SyncJob.schedule(this);
            try {
                JSONObject r = Store.call(this, new JSONObject().put("action", "status"));
                ui(() -> {
                    Store.p(this).edit().putInt("next", r.optInt("next")).commit(); CarService.refresh();
                    start.setText("" + r.optInt("next"));
                    info.setText("次は " + r.optInt("next") + "番から（登録は " + r.optInt("max") + "番まで）\n" + r.optString("warning"));
                    go.setEnabled(true); refreshLog(); talkNow();
                });
            } catch (Exception e) { ui(() -> { start.setText("" + Store.next(this)); info.setText("シートに接続できません：" + e.getMessage()); go.setEnabled(true); refreshLog(); talkNow(); }); }
        }).start();
    }
    private void begin() {
        int from = num(start, 0), n = num(count, 30);
        if (from < 1) { info.setText("開始番号を入れてください"); return; }
        go.setEnabled(false); info.setText("問題を取得中…");
        new Thread(() -> {
            try {
                List<Problems.Item> l = Store.items(this, from, n);
                List<String> bad = Problems.errors(l, from);
                if (!bad.isEmpty()) throw new Exception(String.join("\n", bad));
                String text = Problems.prompt(l, false);
                ui(() -> { go.setEnabled(true); Store.log(this, l.get(0).no + "〜" + l.get(l.size() - 1).no + "番を取得（" + l.size() + "問）"); watch(l.get(0).no); share(text); });
            } catch (Exception e) { ui(() -> { go.setEnabled(true); info.setText("開始できません：" + e.getMessage()); }); }
        }).start();
    }
    private void watch(int from) {
        WatchService.start(this, from);
        refreshLog(); ui.postDelayed(watchUi, 500);
    }
    /** 共有で渡す。クリップボードにも入れておき、共有できない場合は貼り付けてもらう */
    private void share(String text) {
        clip(text);
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(GPT).putExtra(Intent.EXTRA_TEXT, text);
        try { startActivity(i); Store.log(this, "ChatGPT に共有" + (GptHelper.arm() ? "（自動送信あり）" : "")); }
        catch (Exception e) {
            Store.log(this, "共有不可。貼り付けが必要: " + e.getClass().getSimpleName());
            Intent o = getPackageManager().getLaunchIntentForPackage(GPT);
            if (o != null) startActivity(o); else info.setText("ChatGPT アプリが見つかりません");
        }
    }
    private void save() { Store.p(this).edit().putString("url", url.getText().toString().trim()).putString("token", token.getText().toString().trim()).putInt("count", Math.max(1, Math.min(50, num(count, 30)))).commit(); }
    private void refreshLog() { log.setText("未送信 " + Store.pending(this) + "件\n\n" + Store.p(this).getString("log", "")); }
    private void ui(Runnable r) { runOnUiThread(() -> { if (!isDestroyed()) r.run(); }); }
    private int num(EditText e, int d) { try { return Integer.parseInt(e.getText().toString().trim()); } catch (Exception x) { return d; } }
    private void clip(String s) { getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("英語学習", s)); }
    private TextView text(LinearLayout v, String s, int size) { TextView t = new TextView(this); t.setText(s); t.setTextSize(size); v.addView(t); return t; }
    private EditText field(LinearLayout v, String label, String val, boolean number) {
        text(v, label, 13); EditText e = new EditText(this); e.setText(val); e.setSingleLine(true);
        if (number) e.setInputType(InputType.TYPE_CLASS_NUMBER); v.addView(e); return e;
    }
    private Button button(LinearLayout v, String s, Runnable r) { Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setOnClickListener(x -> r.run()); v.addView(b); return b; }
}
