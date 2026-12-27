package com.naachi.eigolog;

import java.text.Normalizer;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** ChatGPT の画面に出た文字から、最後に完了した番号だけを拾う（Android に依存しない部分）。読めなければ 0 のまま */
final class Done {
    private static final Pattern ASK = Pattern.compile("第\\s*(\\d{1,4})\\s*[問番]|^(\\d{1,4})\\s*番\\s*[。、,.:：]");
    private static final Pattern END = Pattern.compile("最後に完了した(?:登録)?番号は[、\\s]*第?\\s*(\\d{1,4})");
    private static final Pattern MANY = Pattern.compile("第\\s*\\d{1,4}\\s*問");
    private static final Pattern MOVE = Pattern.compile("(\\d{1,4})\\s*番に切り替えます");
    private final int from, to; private final Set<String> old = new HashSet<>();
    private int asked = 0, said = 0, saidAt = 0, last = 0;
    /** @param to 渡した最後の番号 */
    Done(int from, int to) { this.from = from; this.to = to; }

    /** 会話が始まる前から画面にあった文字は、前の回のものかもしれないので使わない */
    void before(Collection<String> texts) { old.addAll(texts); }
    /** ChatGPT が切り替えを伝えていたら、次に渡す最初の番号。なければ 0 */
    int move(Collection<String> texts) {
        for (String raw : texts) if (raw.startsWith("登録英文：")) return 0;
        int n = 0;
        for (String raw : texts) {
            if (old.contains(raw)) continue;
            String s = Normalizer.normalize(raw, Normalizer.Form.NFKC); if (s.contains("【") || s.startsWith("・")) continue;
            Matcher m = MOVE.matcher(s); while (m.find()) n = Integer.parseInt(m.group(1));
            if (n == 0 && s.contains("用意した問題は終わりです")) n = to + 1;
        }
        return n;
    }
    /** 画面の文字を渡すたびに、分かっている完了番号を返す。まだ分からなければ 0 */
    int read(Collection<String> texts) {
        int end = 0; boolean all = false;
        // 渡した問題文が1行ずつ見えている間は、出題と区別できないので読まない
        for (String raw : texts) if (raw.startsWith("登録英文：")) return last;
        for (String raw : texts) {
            if (old.contains(raw)) continue;
            String s = Normalizer.normalize(raw, Normalizer.Form.NFKC).trim();
            // こちらから渡した問題文そのもの
            if (s.contains("登録英文:") || s.contains("【") || s.startsWith("日本語:") || count(s) > 3) continue;
            Matcher m = ASK.matcher(s);
            while (m.find()) { int n = Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2)); if (n >= from && n <= to) asked = Math.max(asked, n); }
            m = END.matcher(s);
            while (m.find()) { int n = Integer.parseInt(m.group(1)); if (n >= from && n <= to) end = Math.max(end, n); }
            if (s.contains("用意した問題は終わりです")) all = true;
        }
        if (all && asked == to) return last = to;
        if (end > said || end > 0 && saidAt == 0) { said = end; saidAt = asked; }
        // ChatGPT が言った番号を優先。その後さらに問題が進んでいたら、出題された番号の1つ前まで
        int n = said > 0 && saidAt == asked ? said : Math.max(said, asked - 1);
        return last = n >= from ? n : 0;
    }
    private static int count(String s) { Matcher m = MANY.matcher(s); int n = 0; while (m.find()) n++; return n; }
}
