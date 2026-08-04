package io.github.liquidcatmofu.abs.authorization;

public sealed interface AuthorizationScope permits
        SpeechAuthorizationScope,
        StaticAudioAuthorizationScope,
        OrganizationAuthorizationScope,
        WorldObjectAuthorizationScope,
        GlobalAuthorizationScope {
}
