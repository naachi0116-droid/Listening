package com.naachi.eigolog;

import android.content.Context;
import android.content.Intent;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.media.MediaBrowserService;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/**
 * Android Auto の「メディア」に出す操作画面。音は出さず、音声フォーカスも取らない（ChatGPT の音声を止めないため）。
 * 再生＝ChatGPT を開いて練習を始める（声の「スピーキング練習を再生して」も同じ）／一時停止・■＝終了して記録／次・前＝最後に完了した番号を1つ進める・戻す
 */
public class CarService extends MediaBrowserService {
    private static CarService me;
    private MediaSession session;

    /** 状態が変わったら車の画面を描き直す */
    static void refresh() { new Handler(Looper.getMainLooper()).post(() -> { if (me != null) me.draw(); }); }

    private static volatile String note = ""; private static volatile long noteUntil = 0;
    /** 車の画面に短い案内を出す */
    static void say(String s) { note = s; noteUntil = System.currentTimeMillis() + 15_000; refresh(); new Handler(Looper.getMainLooper()).postDelayed(CarService::refresh, 15_500); }

    @Override public BrowserRoot onGetRoot(String pkg, int uid, Bundle hints) { return new BrowserRoot("root", null); }
    @Override public void onLoadChildren(String parent, Result<List<MediaBrowser.MediaItem>> r) {
        List<MediaBrowser.MediaItem> l = new ArrayList<>();
        l.add(new MediaBrowser.MediaItem(new MediaDescription.Builder().setMediaId("gpt").setTitle("ChatGPTで練習を始める")
            .setSubtitle("スマホのロックを外しておいてください").build(), MediaBrowser.MediaItem.FLAG_PLAYABLE));
        l.add(new MediaBrowser.MediaItem(new MediaDescription.Builder().setMediaId("start").setTitle("学習時間の計測を始める")
            .setSubtitle("問題の送信と音声会話の開始はスマホで").build(), MediaBrowser.MediaItem.FLAG_PLAYABLE));
        r.sendResult(l);
    }
    @Override public void onCreate() {
        super.onCreate(); me = this; born = System.currentTimeMillis();
        session = new MediaSession(this, "eigolog");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { play(0); }
            /** 車の音声アシスタントから。「320番から」が入っていれば、その番号から */
            @Override public void onPlayFromSearch(String q, Bundle b) {
                String s = q == null ? "" : q; Store.log(CarService.this, "車の声の指示: " + s);
                Talk t = Talk.parse(s); play(t.from > 0 ? t.from : Math.max(0, Talk.number(s)));
            }
            @Override public void onPlayFromMediaId(String id, Bundle b) { if ("gpt".equals(id)) CarStart.go(CarService.this); else start(); }
            @Override public void onPause() { stop(); }
            @Override public void onStop() { stop(); }
            @Override public void onSkipToNext() { number(1); }
            @Override public void onSkipToPrevious() { number(-1); }
            @Override public void onCustomAction(String a, Bundle b) { if (a.equals("end")) stop(); if (a.equals("speech")) speech(); if (a.equals("gpt")) CarStart.go(CarService.this); }
        });
        session.setActive(true);
        setSessionToken(session.getSessionToken());
        draw();
    }
    private long born = 0;
    private void play(int no) {
        if (WatchService.running && Store.active(CarService.this) != null) return; // もう会話中
        // 車につないだ直後は、Android Auto が自動で再生を押すことがある。勝手に始めない
        if (no == 0 && System.currentTimeMillis() - born < 8000) { say("もう一度、再生を押すと始まります"); return; }
        CarStart.go(this, no);
    }
    private void start() {
        if (WatchService.running) return;
        noteUntil = 0;
        try { WatchService.start(this, Store.next(this)); }
        catch (Exception e) { Store.log(this, "車からの開始に失敗: " + e); }
        draw();
    }
    private void stop() {
        if (!WatchService.running) { draw(); return; }
        try { startService(new Intent(this, WatchService.class).setAction("stop")); }
        catch (Exception e) { Store.log(this, "車からの終了に失敗: " + e); }
    }
    private void speech() {
        try { Intent i = new Intent(this, WatchService.class).setAction("speech"); if (WatchService.running) startService(i); else startForegroundService(i); }
        catch (Exception e) { Store.log(this, "車からの録音に失敗: " + e); }
    }
    private void number(int d) { Store.log(this, "車で番号変更: " + Store.shiftEndNo(this, d)); draw(); }

    private void draw() {
        JSONObject a = Store.active(this), last = Store.last(this);
        String title, sub; long pos = 0; boolean on = WatchService.running;
        if (a != null && on) {
            int done = a.optInt("done");
            title = done > 0 ? done + "番まで完了" : a.optInt("from") + "番から練習中";
            sub = "次・前のボタンで完了番号を変更"; pos = System.currentTimeMillis() - a.optLong("start");
        } else if (on) { title = "音声会話の開始を待っています"; sub = "ChatGPTが開かないときは、吹き出しのボタンを押してください"; }
        else if (last != null) {
            Object no = last.opt("endNo");
            title = last.optLong("minutes") + "分を記録しました";
            sub = no instanceof Integer ? no + "番まで完了" : "次のボタンで完了番号を入力（未入力）";
        } else { title = "次は " + Store.next(this) + "番から"; sub = "再生ボタンでChatGPTと練習を始めます"; }
        if (Speech.state != Speech.State.IDLE) {
            title = Speech.state == Speech.State.RECORDING ? "スピーチを録音中" : "スピーチの準備"; sub = Speech.message;
            pos = Speech.startedAt > 0 ? System.currentTimeMillis() - Speech.startedAt : 0;
        }
        if (System.currentTimeMillis() < noteUntil) { sub = title; title = note; }
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, sub).putString(MediaMetadata.METADATA_KEY_ALBUM, "スピーキング練習").build());
        PlaybackState.Builder s = new PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP
                | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID | PlaybackState.ACTION_PLAY_FROM_SEARCH | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
            .setState(on ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, pos, on && a != null ? 1f : 0f);
        if (a == null) s.addCustomAction(new PlaybackState.CustomAction.Builder("gpt", "ChatGPTで練習", R.drawable.ic_gpt).build());
        s.addCustomAction(new PlaybackState.CustomAction.Builder("speech", Speech.state == Speech.State.IDLE ? "スピーチを録音" : "録音を終了", R.drawable.ic_rec).build());
        if (on) s.addCustomAction(new PlaybackState.CustomAction.Builder("end", "学習終了", R.drawable.ic_end).build());
        session.setPlaybackState(s.build());
    }
    @Override public void onDestroy() { me = null; session.release(); super.onDestroy(); }
}
