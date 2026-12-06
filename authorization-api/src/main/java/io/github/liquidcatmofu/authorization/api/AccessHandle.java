package io.github.liquidcatmofu.authorization.api;
import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;
import java.time.Instant;
/** Read-only capability contract. Implementing this interface does not produce a valid capability. Never persist it. */
public interface AccessHandle {
    SpeechActorRef actor();
    Instant expiresAt();
    long grantRevision();
}
