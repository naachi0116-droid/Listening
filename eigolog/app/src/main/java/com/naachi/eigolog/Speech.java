package com.naachi.eigolog;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 1分間スピーチの録音。音声を失わないことを最優先にする。
 * 録音中はアプリ内に書き続け、終わったら「Recordings/英語スピーチ」に WAV で保存する。保存を確認できるまで元データは消さない。
 */
final class Speech {
    enum State { IDLE, WAITING, RECORDING, SAVING }
    static volatile State state = State.IDLE;
    static volatile String message = "";
    static volatile long startedAt = 0;
    static volatile boolean allowSilence = false; // 自動テスト専用（仮想端末のマイクは無音のことがある）
    private static final long LIMIT = 5 * 60_000L, WAIT = 90_000L;
    private final Context c; private final Runnable changed; private final Handler h = new Handler(Looper.getMainLooper());
    private volatile boolean stop; private long since;

    Speech(Context c, Runnable changed) { this.c = c.getApplicationContext(); this.changed = changed; }
    private void set(State s, String m) { h.post(() -> { state = s; message = m; Store.log(c, "スピーチ: " + m); changed.run(); }); }
    static File dir(Context c) { File d = new File(c.getFilesDir(), "speech"); d.mkdirs(); return d; }

    void begin() {
        if (state != State.IDLE) return;
        state = State.WAITING; stop = false; since = System.currentTimeMillis();
        if (otherMic()) { GptHelper.endVoice(); set(State.WAITING, "ChatGPTの音声会話を閉じてください。閉じると自動で録音が始まります"); }
        poll();
    }
    void end() { stop = true; }
    private boolean otherMic() { return !c.getSystemService(AudioManager.class).getActiveRecordingConfigurations().isEmpty(); }
    private void poll() {
        if (stop) { set(State.IDLE, "録音を取りやめました"); return; }
        if (otherMic()) {
            if (System.currentTimeMillis() - since > WAIT) set(State.IDLE, "ほかのアプリがマイクを使用中のため、録音していません");
            else h.postDelayed(this::poll, 400);
            return;
        }
        try { ToneGenerator t = new ToneGenerator(AudioManager.STREAM_MUSIC, 80); t.startTone(ToneGenerator.TONE_PROP_BEEP, 200); h.postDelayed(t::release, 500); } catch (RuntimeException e) { }
        h.postDelayed(() -> new Thread(this::record, "speech").start(), 600); // 合図の音が録音に入らないようにする
    }
    private void record() {
        long at = System.currentTimeMillis(); File f = new File(dir(c), at + ".pcm"); AudioRecord r = null; String err = null;
        try {
            int size = Math.max(Wav.RATE, 4 * AudioRecord.getMinBufferSize(Wav.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
            r = new AudioRecord(MediaRecorder.AudioSource.MIC, Wav.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
            // 毎回同じ条件で比べられるよう、車やイヤホンではなくスマホ本体のマイクを使う
            for (AudioDeviceInfo d : c.getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_INPUTS)) if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_MIC) { r.setPreferredDevice(d); break; }
            r.startRecording();
            if (r.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new Exception("マイクを使えません");
            startedAt = System.currentTimeMillis(); set(State.RECORDING, "録音中");
            byte[] b = new byte[9600]; long checked = 0;
            try (FileOutputStream o = new FileOutputStream(f)) {
                while (!stop && System.currentTimeMillis() - startedAt < LIMIT) {
                    int n = r.read(b, 0, b.length); if (n < 0) throw new Exception("録音エラー " + n);
                    o.write(b, 0, n);
                    if (checked == 0 && System.currentTimeMillis() - startedAt > 4000) { checked = 1; if (!allowSilence && Wav.sound(f) == 0) throw new Exception("音が入っていません。アプリの画面から始めてください"); }
                }
                o.getFD().sync();
            }
        } catch (Exception e) { err = e.getMessage(); }
        finally { if (r != null) { try { r.stop(); } catch (IllegalStateException e) { } r.release(); } }
        set(State.SAVING, "保存中");
        try {
            String s = f.exists() && f.length() > 0 ? save(c, f) : null;
            set(State.IDLE, err != null ? "録音できませんでした：" + err : s == null ? "音が入っていなかったため、保存していません" : s);
        } catch (Exception e) { set(State.IDLE, "フォルダに保存できず、アプリ内に残しています。次に開いたとき保存し直します：" + e.getMessage()); }
        startedAt = 0;
    }
    /** WAV にして共有フォルダへ保存し、大きさを確かめてから元データを消す。無音なら null */
    static synchronized String save(Context c, File f) throws Exception {
        double sec = Wav.seconds(f), snd = Wav.sound(f);
        if (snd == 0 && !allowSilence) { f.delete(); return null; }
        String name = "英語スピーチ_" + Store.fmt("yyyy-MM-dd_HHmmss", Long.parseLong(f.getName().replace(".pcm", ""))) + ".wav";
        ContentResolver cr = c.getContentResolver(); ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name); v.put(MediaStore.MediaColumns.MIME_TYPE, "audio/x-wav");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, (Build.VERSION.SDK_INT >= 31 ? Environment.DIRECTORY_RECORDINGS : Environment.DIRECTORY_MUSIC) + "/英語スピーチ");
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri u = cr.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
        if (u == null) throw new Exception("保存先を作れません");
        try {
            try (OutputStream o = cr.openOutputStream(u)) { Wav.write(f, o); }
            long size; try (android.os.ParcelFileDescriptor p = cr.openFileDescriptor(u, "r")) { size = p.getStatSize(); }
            if (size != f.length() / 2 * 2 + 44) throw new Exception("保存したファイルの大きさが合いません");
            v.clear(); v.put(MediaStore.MediaColumns.IS_PENDING, 0); cr.update(u, v, null, null);
        } catch (Exception e) { cr.delete(u, null, null); throw e; }
        f.delete();
        return "保存しました：" + name + "（" + Math.round(sec) + "秒" + (snd < sec * 0.2 && !allowSilence ? "。無音が多いので聞いて確かめてください" : "") + "）";
    }
    /** 強制終了などで残った録音を保存し直す */
    static void recover(Context c) {
        File[] l = dir(c).listFiles(); if (state != State.IDLE || l == null) return;
        for (File f : l) if (f.getName().endsWith(".pcm")) try { String s = save(c, f); if (s != null) Store.log(c, "中断した録音を復元。" + s); } catch (Exception e) { Store.log(c, "録音の復元に失敗: " + e.getMessage()); }
    }
    /** 保存済みの録音（新しい順）。{表示名, Uri} */
    static List<String[]> list(Context c) {
        List<String[]> l = new ArrayList<>(); Uri base = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        try (Cursor q = c.getContentResolver().query(base, new String[]{"_id", "_display_name"}, "_display_name LIKE '英語スピーチ_%'", null, "_display_name DESC")) {
            while (q != null && q.moveToNext()) l.add(new String[]{q.getString(1).replace("英語スピーチ_", "").replace(".wav", ""), ContentUris.withAppendedId(base, q.getLong(0)).toString()});
        } catch (Exception e) { Store.log(c, "録音一覧を読めません: " + e.getMessage()); }
        return l;
    }
}
