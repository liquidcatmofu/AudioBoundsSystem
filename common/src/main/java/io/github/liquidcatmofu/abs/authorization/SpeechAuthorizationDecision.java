package io.github.liquidcatmofu.abs.authorization;

public record SpeechAuthorizationDecision(boolean allowed, String code, String message) {
    public SpeechAuthorizationDecision {
        if (code == null || code.isBlank()) throw new IllegalArgumentException("decision code is required");
        if (message == null || message.isBlank()) throw new IllegalArgumentException("decision message is required");
    }

    public static SpeechAuthorizationDecision allow() {
        return new SpeechAuthorizationDecision(true, "AUTHORIZED", "Access is authorized");
    }

    public static SpeechAuthorizationDecision deny(String code, String message) {
        return new SpeechAuthorizationDecision(false, code, message);
    }
}
