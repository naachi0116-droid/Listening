package com.naachi.eigolog;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * 「会話のマイク」だけを学習として数える（Android に依存しない部分）。
 * 30秒以上続いた使い方（録音の種類）を会話とみなし、その後に別の種類でマイクが使われても（音声入力など）会話の続きにしない。
 * 会話が止まって5秒以内に種類だけ変わったときは、同じ会話の切り替え（車のマイクへの変更など）とみなす。
 */
public final class MicFilter {
    static final long LOCK = 30_000, SWITCH = 5_000;
    private final Map<Integer, Long> since = new HashMap<>();
    private int lock = Integer.MIN_VALUE; private long offAt = 0;

    /** @param own 自分のアプリのスピーチ録音中。練習の一部なので数える */
    public boolean inUse(Set<Integer> sources, boolean own, long now) {
        if (own) return true;
        since.keySet().retainAll(sources);
        for (int s : sources) since.putIfAbsent(s, now);
        if (lock == Integer.MIN_VALUE) {
            for (int s : sources) if (now - since.get(s) >= LOCK) lock = s;
            return !sources.isEmpty();
        }
        if (sources.contains(lock)) { offAt = 0; return true; }
        if (offAt == 0) offAt = now;
        for (int s : sources) if (since.get(s) - offAt <= SWITCH) { lock = s; offAt = 0; return true; }
        return false;
    }
}
