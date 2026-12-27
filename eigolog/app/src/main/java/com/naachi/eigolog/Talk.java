package com.naachi.eigolog;

/** 声の指示の読み取り（Android に依存しない部分）。決まった言い方だけを解釈し、分からないものは推測しない */
public final class Talk {
    public int from = -1, done = -1, count = -1;
    public boolean start, stop, skip;
    public boolean understood() { return from > 0 || done > 0 || count > 0 || start || stop || skip; }

    public static Talk parse(String raw) {
        Talk t = new Talk(); String s = digits(raw);
        t.from = num(s, "(\\d+)(?:番|問目|番目)?(?:から|スタート)");
        t.done = num(s, "(\\d+)(?:番|問目|番目)?(?:まで|で終わ|が最後)");
        t.count = num(s, "(\\d+)問(?!目)");
        t.stop = s.matches(".*(やめ|キャンセル|中止|閉じて|ストップ|いいえ).*");
        t.skip = s.matches(".*(わから|分から|覚えて(い)?ない|スキップ|忘れ).*");
        t.start = !t.stop && !t.skip && s.matches(".*(始め|はじめ|開始|スタート|お願い|はい|オーケー|(?i:ok)|いいよ|続きから).*");
        return t;
    }
    /** 番号だけを答えたとき（「322」「322番」「322番です」） */
    public static int bare(String raw) { return num(digits(raw), "^\\D{0,4}(\\d+)(?:番|番目)?(?:です|まで|まで終わ.*|まで完了.*|(?:を|に|が).*|だよ|。)*$"); }
    /** 文の途中にある「320番」 */
    static int number(String raw) { return num(digits(raw), "(\\d+)番"); }
    private static int num(String s, String re) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(re).matcher(s);
        if (!m.find() || m.group(1).length() > 5) return -1;
        return Integer.parseInt(m.group(1));
    }
    /** 空白を除き、全角数字と漢数字を算用数字にする */
    static String digits(String s) {
        StringBuilder o = new StringBuilder(), k = new StringBuilder();
        s = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC).replaceAll("[\\s,、]", "") + "\0";
        for (char c : s.toCharArray()) {
            if ("〇零一二三四五六七八九十百千".indexOf(c) >= 0) { k.append(c); continue; }
            if (k.length() > 0) { o.append(kanji(k.toString())); k.setLength(0); }
            if (c != 0) o.append(c);
        }
        return o.toString();
    }
    private static String kanji(String k) {
        String d = "〇一二三四五六七八九";
        if (!k.matches(".*[十百千].*")) { StringBuilder b = new StringBuilder(); for (char c : k.toCharArray()) b.append(c == '零' ? 0 : d.indexOf(c)); return b.toString(); }
        int total = 0, cur = 0;
        for (char c : k.toCharArray()) {
            int u = c == '十' ? 10 : c == '百' ? 100 : c == '千' ? 1000 : 0;
            if (u > 0) { total += (cur == 0 ? 1 : cur) * u; cur = 0; } else cur = Math.max(0, d.indexOf(c));
        }
        return "" + (total + cur);
    }
}
