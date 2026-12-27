package com.naachi.eigolog;

import android.app.ActivityOptions;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Display;
import java.util.List;

/** 車のボタンから、スマホの ChatGPT を開いて問題を渡し、音声会話まで始める。スマホのロックが外れているときだけ */
final class CarStart {
    private static volatile boolean busy = false;
    static void go(Context c) { go(c, 0); }
    /** @param want 始める番号。0 なら続きから */
    static void go(Context c, int want) {
        if (busy) return;
        Context g = GptHelper.context();
        if (g == null) { CarService.say("スマホで「ChatGPTの自動送信」を許可してください"); return; }
        if (c.getSystemService(KeyguardManager.class).isKeyguardLocked()) { Store.log(c, "車から開始: ロック中"); CarService.say("停車して、スマホのロックを外してください"); return; }
        busy = true; CarService.say("ChatGPTを開いています");
        new Thread(() -> {
            try {
                int from = want > 0 ? want : Store.next(c);
                if (want <= 0 && Store.online(c)) try { from = Store.call(c, new org.json.JSONObject().put("action", "status")).optInt("next", from); } catch (Exception e) { Store.log(c, "車から開始: 番号はスマホの控えを使用"); }
                List<Problems.Item> l = Store.items(c, from, Store.p(c).getInt("count", 30));
                List<String> bad = Problems.errors(l, from);
                if (!bad.isEmpty()) throw new Exception(bad.get(0));
                String text = Problems.prompt(l, false); int no = l.get(0).no; Store.handed(c, l);
                new Handler(Looper.getMainLooper()).post(() -> open(c, no, text));
            } catch (Exception e) { busy = false; Store.log(c, "車から開始できません: " + e.getMessage()); CarService.say("開始できません：" + e.getMessage()); }
        }).start();
    }
    @SuppressWarnings("deprecation")
    static void open(Context c, int no, String text) {
        busy = false; Context g = GptHelper.context();
        if (g == null) { CarService.say("自動送信の許可が切れました"); return; }
        try {
            // 画面が消えていれば点け、送信と音声ボタンを押し終わるまで消えないようにする
            c.getSystemService(PowerManager.class).newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP, "eigolog:car").acquire(100_000);
            if (!WatchService.running) WatchService.start(c, no);
            g.startActivity(new Intent(Intent.ACTION_SEND).setIdentifier("" + System.nanoTime()).setType("text/plain").setPackage(Correct.GPT).putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle());
            GptHelper.arm(); Store.log(c, "車のボタンから ChatGPT を開きました（" + no + "番から）");
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (GptHelper.seen()) return;
                Store.log(c, "車から開始: ChatGPT の画面が見つかりません"); CarService.say("ChatGPTを開けませんでした");
            }, 12_000);
        } catch (Exception e) { Store.log(c, "車から開始できません: " + e); CarService.say("ChatGPTを開けませんでした"); }
    }
}
