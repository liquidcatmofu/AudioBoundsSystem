package io.github.liquidcatmofu.abs.speech;

/** A management operation saw a different resource state or revision than expected. */
public final class SpeechManagementConflict extends IllegalStateException {
    public SpeechManagementConflict(String message) { super(message); }
}
