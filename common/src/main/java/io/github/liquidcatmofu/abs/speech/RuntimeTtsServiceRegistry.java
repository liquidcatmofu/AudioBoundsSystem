package io.github.liquidcatmofu.abs.speech;

import java.util.Optional;

/** Process-wide optional Runtime Speech service, analogous to the stable TTS bridge slot. */
public final class RuntimeTtsServiceRegistry {
    private static volatile RuntimeTtsService service;

    private RuntimeTtsServiceRegistry() {}

    public static synchronized void set(RuntimeTtsService value) {
        if (value == null) throw new IllegalArgumentException("service must not be null");
        if (service != null && service != value) {
            throw new IllegalStateException("Runtime TTS service is already registered");
        }
        service = value;
    }

    public static Optional<RuntimeTtsService> get() {
        return Optional.ofNullable(service);
    }

    public static synchronized void clear(RuntimeTtsService expected) {
        if (service == expected) service = null;
    }
}
