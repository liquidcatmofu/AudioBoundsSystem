package io.github.liquidcatmofu.abs.speech;

import io.github.liquidcatmofu.abs.authorization.SpeechAccessHandle;

import java.util.concurrent.CompletableFuture;

public interface RuntimeTtsService {
    CompletableFuture<SpeechResolutionResult> prepare(SpeechAccessHandle access, SpeechRequest request);

    SpeechAvailability checkAvailability(SpeechAccessHandle access, SpeechRequest request);

    void cancel(SpeechAccessHandle access, SpeechRequestId requestId);
}
