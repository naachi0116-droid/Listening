package fake;
import android.app.Activity; import android.media.*; import android.os.*; import android.widget.*;
public class Main extends Activity {
    private AudioRecord rec;
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b); LinearLayout v = new LinearLayout(this); v.setOrientation(1); setContentView(v);
        EditText e = new EditText(this); e.setMaxLines(4); e.setText(getIntent().getStringExtra("android.intent.extra.TEXT")); v.addView(e);
        Button dict = new Button(this); dict.setContentDescription("音声入力"); v.addView(dict); dict.setOnClickListener(x -> { throw new RuntimeException("違うボタン"); });
        Button send = new Button(this); send.setContentDescription("送信"); v.addView(send);
        Button voice = new Button(this); voice.setContentDescription("音声モードを開始"); v.addView(voice);
        android.net.Uri u = getIntent().getParcelableExtra("android.intent.extra.STREAM"); long[] size = {0};
        if (u != null) { // 録音を受け取った場合：読み込みが終わるまで送信できない
            send.setEnabled(false); new Handler().postDelayed(() -> send.setEnabled(true), 4000);
            try (java.io.InputStream in = getContentResolver().openInputStream(u)) { byte[] h = new byte[4]; in.read(h); if (new String(h).equals("RIFF")) size[0] = in.available(); } catch (Exception x) { throw new RuntimeException(x); }
        }
        String reply = u == null ? "準備できました。" : size[0] > 100000 ? "文字起こし…\n【添削おわり】" : "音声を確認できません";
        send.setOnClickListener(x -> { TextView p = new TextView(this); p.setMaxLines(3); p.setText(e.getText().toString()); v.addView(p); e.setText(""); new Handler().postDelayed(() -> { TextView t = new TextView(this); t.setText(reply); v.addView(t); }, 2500); });
        voice.setOnClickListener(x -> { rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, 16, 2, 6400); rec.startRecording();
            String all = getIntent().getStringExtra("android.intent.extra.TEXT") + "";
            boolean a = all.contains("】全2問\n\n第9問"), b2 = all.contains("】全2問\n\n第11問"), c = all.contains("】全2問\n\n第30問");
            if (a || b2 || c) { Button end = new Button(this); end.setContentDescription("音声モードを終了"); v.addView(end, 0); end.setOnClickListener(y -> { rec.release(); rec = null; }); }
            String[] say = a ? new String[]{"第9問。見本9", "第10問。見本10", "用意した問題は終わりです"} : b2 ? new String[]{"第11問。見本11", "30番をやりたい", "30番に切り替えます。お待ちください"} : c ? new String[]{"第30問。見本30", "第31問。見本31", "正解です。Sample 31."} : new String[]{"第7問。見本7", "次", "第8問。見本8", "50番からやりたい", "最後に完了した番号は8番です。音声を閉じてください"};
            for (int i = 0; i < say.length; i++) { String w = say[i]; new Handler().postDelayed(() -> { TextView t = new TextView(this); t.setText(w); v.addView(t); }, 6000 + i * 3000); } });
    }
    @Override protected void onDestroy() { if (rec != null) rec.release(); super.onDestroy(); }
}
