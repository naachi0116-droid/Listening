package com.naachi.eigolog;

import java.util.ArrayList;
import java.util.List;

/** 取得した問題の検査と、ChatGPT に渡す文の組み立て（Android に依存しない部分） */
public final class Problems {
    public static final class Item {
        public final int no; public final String ja, en;
        public Item(int no, String ja, String en) { this.no = no; this.ja = ja; this.en = en; }
    }
    private static boolean hasJapanese(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 0x3041 && c <= 0x30FA) || (c >= 0x4E00 && c <= 0x9FFF)) return true;
        }
        return false;
    }
    /** 渡してはいけない誤りの一覧。空なら合格 */
    public static List<String> errors(List<Item> items, int from) {
        List<String> e = new ArrayList<>();
        if (items.isEmpty()) e.add(from + "番以降の登録問題がありません");
        int prev = from - 1;
        for (Item i : items) {
            if (i.no <= prev) e.add(i.no + "番: 番号の順序が正しくありません");
            prev = i.no;
            if (i.ja.trim().isEmpty() || !hasJapanese(i.ja)) e.add(i.no + "番: 日本語がありません");
            if (i.en.trim().isEmpty()) e.add(i.no + "番: 英文がありません");
        }
        return e;
    }
    /** @param chatGptRecords true なら、アプリなしで使うとき用に、履歴の記録を ChatGPT に任せる */
    public static String prompt(List<Item> items, boolean chatGptRecords) {
        StringBuilder b = new StringBuilder();
        b.append("英語の音声練習をします。下の【問題データ】だけを使ってください。\n\n【ルール】\n")
         .append("・問題と正解は、必ずこのメッセージの【問題データ】から取る。Googleドライブ、プラグイン、検索で問題を取り直さない。\n")
         .append("・データの順番どおりに、「第○問」と日本語だけを読む。番号は毎回必ず言う。答えやヒントは先に言わない。\n")
         .append("・私が話している間と反復練習中は、相槌・訂正・励ましをせず黙って待つ。\n")
         .append("・答え終わったら採点する。意味が合っていれば正解。必要な訂正だけ短く伝える。\n")
         .append("・その後、同じ番号の英文を一字一句そのまま、自然なアメリカ英語（リンキング、弱化、強弱、イントネーション）で読む。言い換えた文を「登録英文」と呼ばない。\n")
         .append("・回数を指定されたら、説明なしでその回数だけ読む。\n")
         .append("・「次」と言われたときだけ、次の番号へ進む。\n")
         .append(chatGptRecords ? "" : "・「50番をやりたい」のように番号を指定されたら、データにある番号でも、ない番号でも、「50番に切り替えます。お待ちください」と、この形のまま言って黙る（数字は指定された番号）。別のアプリが新しい問題を渡し直す。自分でその問題を出さない。\n")
         .append("・データを確認できないときは、推測で答えず「確認できません」と言う。\n")
         .append("・最後の問題が終わったら「用意した問題は終わりです」と言う。\n")
         .append("\n【応用と組み替え】\n")
         .append("・「応用」「応用文を出して」と言われたら、今の登録英文の表現を使った応用問題を、日本語で1問だけ出す。答えは先に言わない。「もう1問」と言われたら続ける。\n")
         .append("・応用問題は自分で作ってよいが、必ず「応用です」と言ってから出す。登録番号は付けず、登録問題として扱わない。\n")
         .append("・「組み替え」と言われたら、私が主語・目的語・場面などを変えた英文を自分で作って声に出す。その間は黙って待ち、評価や訂正は求められたときだけする。\n")
         .append("・応用や組み替え、英語の質問のあとに「次」と言われたら、登録問題の次の番号へ戻る。番号と順番は変えない。\n");
        b.append(chatGptRecords
            ? "・学習履歴は、開始時と「終了」と言われた時だけ、今までのルールどおり記録する。途中では記録しない。保存できなかったら、そう伝える。\n"
            : "・学習時間と履歴は別のアプリが記録する。スプレッドシートには書き込まない。\n・「終了」と言われたら、「最後に完了した番号は○番です。音声を閉じてください」と、この形のまま言う（○は採点まで終わった登録番号。応用は数えない）。それ以外は言わない。\n");
        b.append("\n【問題データ】全").append(items.size()).append("問\n");
        for (Item i : items) b.append("\n第").append(i.no).append("問\n日本語：").append(i.ja.trim()).append("\n登録英文：").append(i.en.trim()).append('\n');
        b.append("\n【データここまで】\n今は「準備できました」とだけ返事してください。音声会話で「始めて」と言ったら、第").append(items.get(0).no).append("問の日本語から始めてください。");
        return b.toString();
    }
}
