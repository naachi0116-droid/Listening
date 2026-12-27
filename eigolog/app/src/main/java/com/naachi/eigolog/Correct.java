package com.naachi.eigolog;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import java.util.List;

/** スピーチの録音そのものを、本人の ChatGPT アプリに渡して添削してもらう。別の AI や課金 API は使わない */
final class Correct {
    static final String GPT = "com.openai.chatgpt", DONE = "【添削おわり】";
    static final String PROMPT = "英語の1分間スピーチの録音を添付しました。音声を聞いて、日本語で添削してください。\n\n【順番】\n"
        + "1. 話したとおりの文字起こし。言い間違い、言い直し、文法の誤りも直さずに書く。\n"
        + "2. 直すところ。大事なものから3つまで。「元の文 → 直した文」と、理由を一言。\n"
        + "3. 同じ内容を自然なアメリカ英語にした全文。難しい言葉は増やさず、次に自分で言える長さにする。\n"
        + "4. 次に練習する1文。\n\n【ルール】\n"
        + "・内容は変えない。私が言っていないことを足さない。\n"
        + "・発音や間の取り方は、音声から確かめられたことだけ書く。確かめられなければ「発音は確認できません」と書く。\n"
        + "・音声を開けないときは、推測で添削せず「音声を確認できません」とだけ書く。\n"
        + "・スプレッドシートには書き込まない。\n"
        + "・最後の行に、すみ付きかっこ【】で囲んで「添削おわり」と書く。\n"
        + "・そのあと音声会話が始まったら、2と3を声で短く伝え、私の言い直しを聞く。\n\n【データここまで】";

    static boolean auto(Context c) { return Store.p(c).getBoolean("autofix", true); }
    /** まだ渡していない最新の録音だけを、録音直後に渡す */
    static void afterSave(Context c) {
        List<String[]> l = Speech.list(c);
        if (auto(c) && !l.isEmpty() && !l.get(0)[0].equals(Store.p(c).getString("fixed", ""))) send(c);
    }
    static String send(Context c) {
        List<String[]> l = Speech.list(c);
        if (l.isEmpty()) return "録音がまだありません";
        Uri u = Uri.parse(l.get(0)[1]);
        c.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("英語学習", PROMPT));
        Intent i = new Intent(Intent.ACTION_SEND).setIdentifier("" + System.nanoTime()).setType("audio/wav").setPackage(GPT).putExtra(Intent.EXTRA_STREAM, u).putExtra(Intent.EXTRA_TEXT, PROMPT)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        i.setClipData(ClipData.newRawUri("speech", u));
        try {
            c.startActivity(i);
            Store.p(c).edit().putString("fixed", l.get(0)[0]).commit();
            Store.log(c, "録音を ChatGPT に渡しました: " + l.get(0)[0] + (GptHelper.arm(true) ? "（自動送信あり）" : ""));
            return "ChatGPT に録音を渡しました";
        } catch (Exception e) {
            Store.log(c, "録音を直接渡せません: " + e.getClass().getSimpleName());
            return "ChatGPT が録音を直接受け取れませんでした。この画面を送ってください";
        }
    }
}
