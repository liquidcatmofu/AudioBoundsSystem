package io.github.liquidcatmofu.abs.speech;

import java.util.concurrent.CompletableFuture;

public interface RuntimeTtsService {
    CompletableFuture<SpeechResolutionResult> prepare(SpeechRequest request);

    SpeechAvailability checkAvailability(SpeechRequest request);

    void cancel(SpeechRequestId requestId);
}
