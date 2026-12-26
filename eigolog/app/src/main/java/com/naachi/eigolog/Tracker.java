package com.naachi.eigolog;

/**
 * 音声会話の開始・終了判定（Android に依存しない部分）。
 * マイク使用が止まった時刻を終了候補とし、猶予時間内に再開しなければ、その「止まった時刻」で確定する。
 * 画面消灯・ロック・無言・ChatGPT のバックグラウンド移動は入力に含めないので、終了の理由にならない。
 */
public final class Tracker {
    public enum State { WAITING, TALKING, PAUSED, ENDED, EXPIRED }
    public final long graceMs, waitMs;
    public State state = State.WAITING;
    public long armedAt, startAt, stopAt;

    public Tracker(long now, long graceMs, long waitMs) { armedAt = now; this.graceMs = graceMs; this.waitMs = waitMs; }

    /** マイク使用状況の変化、または定期確認のたびに呼ぶ */
    public State update(boolean micInUse, long now) {
        if (state == State.PAUSED && now - stopAt >= graceMs) state = State.ENDED; // 猶予切れの後の再開は別の回
        switch (state) {
            case WAITING:
                if (micInUse) { startAt = now; state = State.TALKING; }
                else if (now - armedAt >= waitMs) state = State.EXPIRED;
                break;
            case TALKING:
                if (!micInUse) { stopAt = now; state = State.PAUSED; }
                break;
            case PAUSED:
                if (micInUse) { stopAt = 0; state = State.TALKING; }
                break;
            default:
        }
        return state;
    }
    public static long minutes(long start, long end) { return Math.max(0, Math.round((end - start) / 60000.0)); }
}
