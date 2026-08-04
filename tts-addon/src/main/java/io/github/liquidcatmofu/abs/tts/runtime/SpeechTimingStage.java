package io.github.liquidcatmofu.abs.tts.runtime;

public enum SpeechTimingStage {
    PROVIDER_QUEUE,
    SYNTHESIS,
    TRANSCODE,
    ABS_REGISTRATION,
    TRANSFER,
    CLIENT_DECODE_START
}
