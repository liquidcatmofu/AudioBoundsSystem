package io.github.liquidcatmofu.abs.library;

/** 再生シーケンスの1ステップ。audioRef は静的な lib: 参照。 */
public class SequenceStep {
    public String audioRef;
    public int    delayTicks;  // 前ステップ終了後の待機（0 = 即時）
    public String label;
}
