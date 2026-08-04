package io.github.liquidcatmofu.abs.speech;

import java.util.Map;

public record SpeechDiagnostic(
        String code,
        Severity severity,
        String message,
        Map<String, String> details
) {
    public SpeechDiagnostic {
        if (code == null || code.isBlank()) throw new IllegalArgumentException("diagnostic code is required");
        if (severity == null) throw new IllegalArgumentException("diagnostic severity is required");
        if (message == null || message.isBlank()) throw new IllegalArgumentException("diagnostic message is required");
        details = details == null ? Map.of() : Map.copyOf(details);
    }

    public static SpeechDiagnostic info(String code, String message) {
        return new SpeechDiagnostic(code, Severity.INFO, message, Map.of());
    }

    public static SpeechDiagnostic warning(String code, String message) {
        return new SpeechDiagnostic(code, Severity.WARNING, message, Map.of());
    }

    public static SpeechDiagnostic error(String code, String message) {
        return new SpeechDiagnostic(code, Severity.ERROR, message, Map.of());
    }

    public enum Severity {
        INFO,
        WARNING,
        ERROR
    }
}
