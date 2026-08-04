package io.github.liquidcatmofu.abs.authorization;

public record StaticAudioAuthorizationScope(StaticAudioOwnership ownership) implements AuthorizationScope {
    public StaticAudioAuthorizationScope {
        if (ownership == null) throw new IllegalArgumentException("static audio ownership is required");
    }
}
