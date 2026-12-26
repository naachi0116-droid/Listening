package com.naachi.eigolog;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final String GPT = "com.openai.chatgpt";
    private TextView info, log;
    private EditText url, token, start, count, endNo;
    private LinearLayout set;
    private Button go;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); v.setPadding(40, 90, 40, 60);
        info = text(v, "", 18);
        start = field(v, "開始番号", "", true); start.setTextSize(30);
        go = button(v, "▶ ChatGPTで学習開始", this::begin); go.setTextSize(22); go.setMinHeight(220);
        endNo = field(v, "前回、最後に完了した番号", "", true);
        button(v, "番号を記録", () -> { String m = WatchService.setEndNo(this, endNo.getText().toString()); refreshLog(); start.setText("" + Store.next(this)); info.setText(m); });
        button(v, "設定と検証", () -> set.setVisibility(set.getVisibility() == View.GONE ? View.VISIBLE : View.GONE));
        set = new LinearLayout(this); set.setOrientation(LinearLayout.VERTICAL); set.setVisibility(View.GONE); v.addView(set);
        button(set, "登録文ファイルを読み込む", () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 7));
        button(set, "計測だけ始める（問題は送らない）", () -> watch(num(start, 0)));
        count = field(set, "1回に渡す問題数", "" + Store.p(this).getInt("count", 30), true);
        url = field(set, "Apps Script の URL", Store.p(this).getString("url", ""), false);
        token = field(set, "合言葉", Store.p(this).getString("token", ""), false);
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        button(set, "設定を保存", () -> { save(); load(); });
        button(set, "検証ログをコピー", () -> clip(Store.p(this).getString("log", "")));
        log = text(set, "", 12);
        ScrollView s = new ScrollView(this); s.addView(v); setContentView(s);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
    }
    @Override protected void onActivityResult(int q, int r, Intent d) {
        super.onActivityResult(q, r, d);
        if (q != 7 || r != RESULT_OK || d == null || d.getData() == null) return;
        try (InputStream in = getContentResolver().openInputStream(d.getData())) {
            ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            int c = Store.load(this, o.toString("UTF-8"));
            token.setText(Store.p(this).getString("token", "")); load();
            Toast.makeText(this, c + "問を読み込みました", Toast.LENGTH_LONG).show();
        } catch (Exception e) { Toast.makeText(this, "読み込めません：" + e.getMessage(), Toast.LENGTH_LONG).show(); }
    }
    @Override protected void onResume() {
        super.onResume(); recover(); refreshLog();
        if (WatchService.running) info.setText("計測中です"); else load();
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
            start.setText("" + Store.next(this)); refreshLog();
            info.setText(has ? "次は " + Store.next(this) + "番から" : "最初に「設定と検証」から登録文ファイルを読み込んでください");
            return;
        }
        info.setText("前回の続きを確認中…"); go.setEnabled(false);
        new Thread(() -> {
            Store.flush(this);
            try {
                JSONObject r = Store.call(this, new JSONObject().put("action", "status"));
                ui(() -> {
                    Store.p(this).edit().putInt("next", r.optInt("next")).commit(); CarService.refresh();
                    start.setText("" + r.optInt("next"));
                    info.setText("次は " + r.optInt("next") + "番から（登録は " + r.optInt("max") + "番まで）\n" + r.optString("warning"));
                    go.setEnabled(true); refreshLog();
                });
            } catch (Exception e) { ui(() -> { start.setText("" + Store.next(this)); info.setText("シートに接続できません：" + e.getMessage()); go.setEnabled(true); refreshLog(); }); }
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
        info.setText("監視を始めました。ChatGPT で音声会話を始めてください"); refreshLog();
    }
    /** 共有で渡す。クリップボードにも入れておき、共有できない場合は貼り付けてもらう */
    private void share(String text) {
        clip(text);
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(GPT).putExtra(Intent.EXTRA_TEXT, text);
        try { startActivity(i); Store.log(this, "ChatGPT に共有"); }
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
