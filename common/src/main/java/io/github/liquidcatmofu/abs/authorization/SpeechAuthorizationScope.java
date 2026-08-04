package io.github.liquidcatmofu.abs.authorization;

public record SpeechAuthorizationScope(SpeechScope scope) implements AuthorizationScope {
    public SpeechAuthorizationScope {
        if (scope == null) throw new IllegalArgumentException("speech scope is required");
    }
}
