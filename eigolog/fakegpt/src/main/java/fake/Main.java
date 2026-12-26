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
        send.setOnClickListener(x -> { e.setText(""); new Handler().postDelayed(() -> { TextView t = new TextView(this); t.setText("準備できました。"); v.addView(t); }, 2500); });
        voice.setOnClickListener(x -> { rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, 16, 2, 6400); rec.startRecording(); });
    }
    @Override protected void onDestroy() { if (rec != null) rec.release(); super.onDestroy(); }
}
