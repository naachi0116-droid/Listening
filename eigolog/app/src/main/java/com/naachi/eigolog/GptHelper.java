package com.naachi.eigolog;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 本人が許可した場合だけ、学習開始の直後に ChatGPT の「送信」と「音声会話」を1回ずつ代わりに押す。
 * 計測中は、完了した番号を記録するために ChatGPT の画面の文字も見る（番号だけを使い、会話の文章は保存も送信もしない）。
 * 対象は ChatGPT アプリだけ。開始から90秒を過ぎたらボタンは押さない。このアプリが渡した文が入力欄にあるときしか送信しない。
 */
public class GptHelper extends AccessibilityService {
    static final Pattern SEND = Pattern.compile("(?i)^(send|send (prompt|message)|submit|送信|(プロンプト|メッセージ)(を|の)?送信(する)?|送信する)$");
    static final Pattern VOICE = Pattern.compile("(?i)(voice|音声|ボイス)");
    static final Pattern NOT_VOICE = Pattern.compile("(?i)(dictat|input|typing|message|read|settings?|音声入力|入力|ディクテ|メッセージ|読み上げ|設定|終了|end|stop|close|mute)");
    private static final String MARK = "【データここまで】";
    private static volatile long until = 0; private static volatile int step = 0; private static volatile boolean fix = false;
    private static GptHelper me;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable look = new Runnable() { @Override public void run() { if (System.currentTimeMillis() < until) { scan(); h.postDelayed(this, 700); } else if (step > 0) giveUp(); } };

    static boolean enabled(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.contains(c.getPackageName() + "/");
    }
    private static final Pattern END = Pattern.compile("(?i)^((end|close|exit|stop).*(voice|conversation|call|chat)|(音声|会話|ボイス).*(終了|閉じ|停止).*|終了)$");
    /** スピーチ録音のボタンを押したときと、番号の切り替えを頼まれたときだけ、ChatGPT が前面にあれば音声会話を閉じる */
    static boolean endVoice() {
        GptHelper g = me; if (g == null) return false;
        AccessibilityNodeInfo r = g.gpt(); if (r == null) return false;
        List<AccessibilityNodeInfo> l = new ArrayList<>(); g.all(r, l, 0);
        for (AccessibilityNodeInfo n : l) { String d = s(n.getContentDescription()); if (d.length() < 40 && END.matcher(d).find() && g.click(n)) { Store.log(g, "音声会話を閉じました（" + d + "）"); return true; } }
        return false;
    }
    /** 裏からでも画面を開けるのは、許可されたこのサービスだけ */
    static Context context() { return me; }
    private static volatile boolean seen = false;
    /** 直前の開始のあと、ChatGPT の画面が見えたか */
    static boolean seen() { return seen; }
    /** 車の画面のほうが操作対象になっていても、スマホ側の ChatGPT を見つける */
    private AccessibilityNodeInfo gpt() {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        if (r != null && Correct.GPT.contentEquals(s(r.getPackageName()))) return r;
        List<android.view.accessibility.AccessibilityWindowInfo> w = null;
        if (android.os.Build.VERSION.SDK_INT >= 30) w = getWindowsOnAllDisplays().get(android.view.Display.DEFAULT_DISPLAY);
        if (w == null) w = getWindows();
        for (android.view.accessibility.AccessibilityWindowInfo x : w) { AccessibilityNodeInfo n = x.getRoot(); if (n != null && Correct.GPT.contentEquals(s(n.getPackageName()))) return n; }
        return null;
    }
    /** 今 ChatGPT の画面に出ている文字。見えていなければ null */
    static List<String> texts() {
        GptHelper g = me; if (g == null) return null;
        try {
            AccessibilityNodeInfo r = g.gpt(); if (r == null) return null;
            List<AccessibilityNodeInfo> l = new ArrayList<>(); g.all(r, l, 0); List<String> t = new ArrayList<>();
            for (AccessibilityNodeInfo n : l) { if (n.isEditable()) continue; String a = s(n.getText()), b = s(n.getContentDescription()); if (!a.isEmpty()) t.add(a); if (!b.isEmpty() && !b.equals(a)) t.add(b); }
            return t;
        } catch (RuntimeException e) { return null; }
    }
    static boolean arm() { return arm(false); }
    /** @param speech 録音の添削なら true。録音の受け渡しと返事に時間がかかるので長めに待つ */
    static boolean arm(boolean speech) {
        if (me == null) return false;
        seen = false; fix = speech; until = System.currentTimeMillis() + (speech ? 240_000 : 90_000); step = 1; me.h.removeCallbacks(me.look); me.h.postDelayed(me.look, 1200); return true;
    }
    @Override protected void onServiceConnected() { me = this; }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }
    @Override public void onDestroy() { me = null; step = 0; until = 0; h.removeCallbacksAndMessages(null); super.onDestroy(); }

    private static String s(CharSequence c) { return c == null ? "" : c.toString().trim(); }
    private void all(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> l, int depth) {
        if (n == null || depth > 60 || l.size() > 1500) return;
        l.add(n); for (int i = 0; i < n.getChildCount(); i++) all(n.getChild(i), l, depth + 1);
    }
    private boolean click(AccessibilityNodeInfo n) {
        for (int i = 0; n != null && i < 4; i++, n = n.getParent()) if (n.isClickable()) return n.isEnabled() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        return false;
    }
    private void scan() {
        AccessibilityNodeInfo root = gpt(); if (root == null) return;
        seen = true;
        List<AccessibilityNodeInfo> l = new ArrayList<>(); all(root, l, 0);
        if (step == 1) {
            boolean mine = false;
            for (AccessibilityNodeInfo n : l) if (n.isEditable() && s(n.getText()).contains(MARK)) mine = true;
            if (!mine) return;
            for (AccessibilityNodeInfo n : l) if (SEND.matcher(s(n.getContentDescription())).find() || (!n.isEditable() && SEND.matcher(s(n.getText())).find()))
                if (click(n)) { step = 2; Store.log(this, "送信ボタンを押しました"); return; }
        } else if (step == 2) {
            boolean ok = false;
            for (AccessibilityNodeInfo n : l) { String t = s(n.getText()); if (!n.isEditable() && (fix ? t.contains(Correct.DONE) : t.startsWith("準備できました") && t.length() < 20)) ok = true; }
            if (!ok) return;
            for (AccessibilityNodeInfo n : l) {
                String d = s(n.getContentDescription());
                if (d.length() < 40 && VOICE.matcher(d).find() && !NOT_VOICE.matcher(d).find() && click(n)) { step = 0; until = 0; Store.log(this, "音声会話のボタンを押しました（" + d + "）"); return; }
            }
        }
    }
    /** 押せなかったときは、調整用にボタン名だけを記録する（会話の本文は記録しない） */
    private void giveUp() {
        Store.log(this, (step == 1 ? "送信ボタン" : "音声ボタン") + "を見つけられませんでした。画面のボタン名: " + names()); step = 0;
    }
    static String buttons() { GptHelper g = me; return g == null ? "" : g.names(); }
    private String names() {
        StringBuilder b = new StringBuilder(); List<AccessibilityNodeInfo> l = new ArrayList<>();
        AccessibilityNodeInfo r = gpt(); if (r != null) all(r, l, 0);
        for (AccessibilityNodeInfo n : l) { String d = s(n.getContentDescription()); if (!d.isEmpty() && d.length() < 40) b.append('[').append(d).append(']'); }
        return b.toString();
    }
}
