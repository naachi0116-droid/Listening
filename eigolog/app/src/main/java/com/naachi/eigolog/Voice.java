package com.naachi.eigolog;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.util.ArrayList;
import java.util.Locale;

/** 端末の読み上げと音声認識で一往復する。課金のある AI は使わない */
final class Voice {
    interface Answer { void got(String text); } // 聞き取れなければ null
    private final Activity a; private final Handler h = new Handler(Looper.getMainLooper());
    private TextToSpeech tts; private SpeechRecognizer sr; private boolean ready, closed; private Runnable later, after;

    Voice(Activity a) {
        this.a = a;
        tts = new TextToSpeech(a, st -> h.post(() -> {
            if (closed) return;
            ready = st == TextToSpeech.SUCCESS && tts.setLanguage(Locale.JAPAN) >= 0;
            if (ready) tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { next(); }
                @Override public void onError(String id) { next(); }
            });
            if (later != null) { Runnable r = later; later = null; r.run(); }
        }));
    }
    private void next() { h.post(() -> { Runnable r = after; after = null; if (r != null && !closed) r.run(); }); }
    void say(String s, Runnable then) {
        if (closed) return;
        if (!ready && later == null) { later = () -> speak(s, then); h.postDelayed(() -> { if (later != null) { Runnable r = later; later = null; r.run(); } }, 4000); return; }
        speak(s, then);
    }
    private void speak(String s, Runnable then) {
        after = then;
        if (!ready || tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, "q") != TextToSpeech.SUCCESS) next();
    }
    void ask(String q, Answer ans) { say(q, () -> listen(ans)); }
    private void listen(Answer ans) {
        if (!SpeechRecognizer.isRecognitionAvailable(a)) { ans.got(null); return; }
        if (sr != null) sr.destroy();
        sr = SpeechRecognizer.createSpeechRecognizer(a);
        boolean[] once = {false};
        sr.setRecognitionListener(new RecognitionListener() {
            private void end(String s) { if (once[0] || closed) return; once[0] = true; h.post(() -> { if (!closed) ans.got(s); }); }
            @Override public void onResults(Bundle b) { ArrayList<String> l = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION); end(l == null || l.isEmpty() ? null : l.get(0)); }
            @Override public void onError(int e) { Store.log(a, "音声認識エラー " + e); end(null); }
            @Override public void onReadyForSpeech(Bundle b) { } @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float v) { } @Override public void onBufferReceived(byte[] b) { }
            @Override public void onEndOfSpeech() { } @Override public void onPartialResults(Bundle b) { } @Override public void onEvent(int t, Bundle b) { }
        });
        sr.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP"));
    }
    void close() { closed = true; h.removeCallbacksAndMessages(null); if (sr != null) sr.destroy(); if (tts != null) tts.shutdown(); }
}
