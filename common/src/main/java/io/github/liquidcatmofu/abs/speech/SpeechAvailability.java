package io.github.liquidcatmofu.abs.speech;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public record SpeechAvailability(
        AvailabilityStatus status,
        Set<SpeechResolutionMethod> availableMethods,
        Optional<Instant> estimatedReadyAt,
        List<SpeechDiagnostic> diagnostics
) {
    public SpeechAvailability {
        if (status == null) throw new IllegalArgumentException("status is required");
        availableMethods = availableMethods == null || availableMethods.isEmpty()
                ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(availableMethods));
        estimatedReadyAt = estimatedReadyAt == null ? Optional.empty() : estimatedReadyAt;
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }
}
