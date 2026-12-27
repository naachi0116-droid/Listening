package com.naachi.eigolog;

import static org.junit.Assert.*;
import android.content.*;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.*;
import android.os.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

/** 仮想端末での通し確認。マイクを使う「別アプリ」として、ボイスメモを使う */
@org.junit.FixMethodOrder(org.junit.runners.MethodSorters.NAME_ASCENDING)
@RunWith(AndroidJUnit4.class)
public class FlowTest {
    private final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
    static { Configurator.getInstance().setUiAutomationFlags(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES); }
    private final UiDevice d = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
    private MediaController mc;
    private void until(String what, long ms, Callable<Boolean> f) throws Exception {
        for (long e = SystemClock.elapsedRealtime() + ms; SystemClock.elapsedRealtime() < e; Thread.sleep(500)) if (f.call()) { System.out.println("OK " + what); return; }
        fail(what + "\n" + Store.p(c).getString("log", ""));
    }
    private String title() { MediaMetadata m = mc.getMetadata(); return m == null ? "" : m.getString(MediaMetadata.METADATA_KEY_TITLE); }
    private void tap(String re) throws Exception { UiObject2 o = d.wait(Until.findObject(By.text(Pattern.compile(re, Pattern.DOTALL))), 15000); assertNotNull(re, o); o.click(); }

    /** 決まった場所・名前のファイルを、最初の画面から2回押すだけで読み込めるか */
    @Test public void a_import() throws Exception {
        Store.p(c).edit().clear().putBoolean("voice", false).commit();
        c.startActivity(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        tap("登録文データを読み込む.*"); tap("登録文データ\\.json");
        until("登録文データの読み込み", 15000, () -> Store.p(c).contains("items") && Store.next(c) == 5);
    }
    @Test public void flow() throws Exception {
        Store.p(c).edit().clear().putBoolean("voice", false).commit();
        d.executeShellCommand("settings put secure enabled_accessibility_services com.naachi.eigolog/com.naachi.eigolog.GptHelper");
        StringBuilder b = new StringBuilder("{\"token\":\"t\",\"next\":5,\"items\":[");
        for (int i = 1; i < 41; i++) b.append(i > 1 ? "," : "").append("[").append(i).append(",\"見本").append(i).append("\",\"Sample ").append(i).append(".\"]");
        assertEquals(40, Store.load(c, b.append("]}").toString()));
        assertEquals(30, Store.items(c, 5, 30).size());

        CountDownLatch up = new CountDownLatch(1); MediaBrowser[] mb = new MediaBrowser[1];
        new Handler(Looper.getMainLooper()).post(() -> { mb[0] = new MediaBrowser(c, new ComponentName(c, CarService.class), new MediaBrowser.ConnectionCallback() {
            @Override public void onConnected() { mc = new MediaController(c, mb[0].getSessionToken()); up.countDown(); } }, null); mb[0].connect(); });
        assertTrue("車載画面に接続", up.await(15, TimeUnit.SECONDS));
        until("車: 次の番号を表示", 5000, () -> title().contains("5番"));
        mc.getTransportControls().play(); Thread.sleep(1500); assertFalse("接続直後の自動再生では始めない", WatchService.running);
        mc.getTransportControls().playFromMediaId("start", null);
        until("車: 計測待ち", 10000, () -> WatchService.running && title().contains("待って"));

        c.startActivity(new Intent().setClassName("com.naachi.voicememo", "com.naachi.voicememo.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Thread.sleep(4000);
        if (Store.active(c) == null) tap(".*(録音|●).*");
        until("別アプリのマイク使用を検知", 30000, () -> Store.active(c) != null);
        mc.getTransportControls().skipToNext(); Thread.sleep(1500); mc.getTransportControls().skipToNext();
        until("車: 完了番号の変更", 5000, () -> title().equals("6番まで完了"));
        Thread.sleep(65000);
        assertNotNull("1分以上続けても計測中", Store.active(c));
        d.sleep(); // 画面を消す。ボイスメモはここで録音を止める作りなので、マイク停止にもなる
        long stopped = System.currentTimeMillis();
        until("3分後に終了を確定", 230000, () -> Store.last(c) != null);
        JSONObject s = Store.last(c);
        assertTrue(s.toString(), Math.abs(stopped - new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm") {{ setTimeZone(java.util.TimeZone.getTimeZone("Europe/Amsterdam")); }}
            .parse(s.getString("date") + " " + s.getString("end")).getTime()) < 75000);
        assertEquals(6, s.getInt("endNo")); assertEquals(7, Store.next(c)); assertEquals(1, Store.pending(c)); until("監視も終わる", 5000, () -> !WatchService.running);
        until("車: 結果を表示", 5000, () -> title().contains("分を記録"));

        d.wakeUp(); d.executeShellCommand("wm dismiss-keyguard");
        c.startActivity(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        tap(".*学習開始.*");
        until("問題の取得と監視開始", 15000, () -> Store.p(c).getString("log", "").contains("7〜36番を取得（30問）") && WatchService.running);
        until("送信を自動で押す", 20000, () -> Store.p(c).getString("log", "").contains("送信ボタンを押しました"));
        until("音声会話を自動で押す", 20000, () -> Store.p(c).getString("log", "").contains("音声会話のボタンを押しました"));
        until("押したあとの会話開始を検知", 20000, () -> Store.active(c) != null);
        until("終了番号を画面から記録", 40000, () -> Store.active(c).optInt("done") == 8);
        // 車のボタンでスピーチ録音。ChatGPT（代役）がマイクを使っている間は待ち、閉じたら自動で始まる
        Speech.allowSilence = true; int had = Speech.list(c).size();
        mc.getTransportControls().sendCustomAction("speech", null);
        Thread.sleep(3000); assertEquals("ChatGPT使用中は録音を始めない", Speech.State.WAITING, Speech.state);
        d.executeShellCommand("am force-stop com.openai.chatgpt");
        until("ChatGPTが閉じたら録音開始", 15000, () -> Speech.state == Speech.State.RECORDING);
        Thread.sleep(6000); mc.getTransportControls().sendCustomAction("speech", null);
        until("録音をフォルダに保存", 15000, () -> Speech.state == Speech.State.IDLE && Speech.message.startsWith("保存しました"));
        assertEquals(had + 1, Speech.list(c).size()); assertNotNull("録音も同じ回の学習として計測", Store.active(c)); assertEquals(0, Speech.dir(c).list().length);
        android.media.MediaPlayer mp = new android.media.MediaPlayer(); mp.setDataSource(c, android.net.Uri.parse(Speech.list(c).get(0)[1])); mp.prepare();
        assertTrue("長さ " + mp.getDuration(), mp.getDuration() > 4500 && mp.getDuration() < 9000); mp.release(); System.out.println("OK 保存した録音を再生できる");
        until("録音を自動でChatGPTに渡す", 20000, () -> Store.p(c).getString("log", "").contains("録音を ChatGPT に渡しました"));
        until("録音の読み込みを待って送信", 30000, () -> Store.p(c).getString("log", "").split("送信ボタンを押しました", -1).length == 3);
        until("添削のあと音声会話を始める", 30000, () -> Store.p(c).getString("log", "").split("音声会話のボタンを押しました", -1).length == 3);
        c.startActivity(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        assertNotNull("計測中の案内", d.wait(Until.findObject(By.textContains("学習時間を計測中")), 10000));
        assertNotNull("開始番号を表示", d.findObject(By.text("7")));
        tap(".*学習を終了する.*");
        until("画面のボタンで終了", 10000, () -> !WatchService.running);
        assertEquals(8, Store.last(c).getInt("endNo")); assertTrue(Store.last(c).getString("by").startsWith("アプリ")); assertEquals(9, Store.next(c));
        assertTrue("添削ボタン", new UiScrollable(new UiSelector().scrollable(true)).scrollTextIntoView("ChatGPTで添削（最新の録音）"));
        // 車のボタンだけで、ホーム画面から ChatGPT（代役）を開き、送信と音声会話まで進む
        d.executeShellCommand("am force-stop com.openai.chatgpt"); d.pressHome(); Thread.sleep(12000);
        Store.p(c).edit().putString("log", "").putInt("count", 2).commit();
        mc.getTransportControls().play();
        until("車: ChatGPTを開く", 15000, () -> Store.p(c).getString("log", "").contains("車のボタンから ChatGPT を開きました"));
        until("車: 送信まで自動", 25000, () -> Store.p(c).getString("log", "").contains("送信ボタンを押しました"));
        until("車: 音声会話まで自動", 25000, () -> Store.p(c).getString("log", "").contains("音声会話のボタンを押しました"));
        until("車: 計測開始", 20000, () -> Store.active(c) != null);
        until("渡した問題が終わったら続きを自動で渡す", 90000, () -> Store.active(c) != null && Store.active(c).getInt("from") == 11);
        assertEquals(9, Store.last(c).getInt("startNo")); assertEquals(10, Store.last(c).getInt("endNo"));
        until("途中で30番を頼まれたら切り替える", 90000, () -> Store.active(c) != null && Store.active(c).getInt("from") == 30);
        assertEquals(11, Store.last(c).getInt("startNo")); assertEquals("", Store.last(c).getString("endNo")); assertEquals(11, Store.next(c)); assertTrue(WatchService.running);
        until("終了と言わなくても最後の問題まで記録", 40000, () -> Store.active(c).optInt("done") == 31);
        mc.getTransportControls().pause(); until("車: 一時停止で終了", 10000, () -> !WatchService.running);
        d.executeShellCommand("am force-stop com.openai.chatgpt"); d.pressHome(); Thread.sleep(12000);
        mc.getTransportControls().playFromSearch("スピーキング練習で20番から", null);
        until("車: 声で番号を指定して開始", 20000, () -> Store.p(c).getString("log", "").contains("開きました（20番から）"));
        until("車: 声の開始で計測", 40000, () -> Store.active(c) != null && Store.active(c).getInt("from") == 20);
        System.out.println(Store.p(c).getString("log", ""));
    }
}
