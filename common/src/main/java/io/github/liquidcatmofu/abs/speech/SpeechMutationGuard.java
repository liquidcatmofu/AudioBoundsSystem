package io.github.liquidcatmofu.abs.speech;

import io.github.liquidcatmofu.abs.authorization.SpeechActorRef;

import java.time.Instant;

/** Called inside the management transaction monitor to revalidate the trusted host context. */
@FunctionalInterface
public interface SpeechMutationGuard {
    SpeechMutationContext recheck();

    static SpeechMutationGuard fixed(SpeechActorRef actor, boolean operator, Instant now) {
        SpeechMutationContext context = new SpeechMutationContext(actor, operator, now);
        return () -> context;
    }
}
