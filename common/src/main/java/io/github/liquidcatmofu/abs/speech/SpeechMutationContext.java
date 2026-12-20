package io.github.liquidcatmofu.abs.speech;

import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;

import java.time.Instant;

/** Trusted host identity, OP state and clock rechecked at commit time. */
public record SpeechMutationContext(SpeechActorRef actor, boolean operator, Instant now) {
    public SpeechMutationContext {
        if (actor == null || now == null) {
            throw new IllegalArgumentException("mutation actor and time are required");
        }
    }
}
