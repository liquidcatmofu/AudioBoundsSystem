package io.github.liquidcatmofu.abs.speech;

/** A resource disappeared before its management mutation committed. */
public final class SpeechResourceNotFoundException extends RuntimeException {
    public SpeechResourceNotFoundException() { super("resource not found"); }
}
