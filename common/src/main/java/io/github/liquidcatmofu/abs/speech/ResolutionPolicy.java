package io.github.liquidcatmofu.abs.speech;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

public record ResolutionPolicy(
        Set<SpeechResolutionMethod> allowedMethods,
        boolean approvedManualOnly,
        boolean allowSubtitleOnly,
        boolean allowLiveSynthesis,
        boolean continueAfterDeadline,
        boolean allowOptimisticUnknownEstimate,
        int maxSegmentCount
) {
    public ResolutionPolicy {
        if (allowedMethods == null || allowedMethods.isEmpty()) {
            throw new IllegalArgumentException("at least one resolution method must be allowed");
        }
        EnumSet<SpeechResolutionMethod> copied = EnumSet.copyOf(allowedMethods);
        if (!allowSubtitleOnly && copied.contains(SpeechResolutionMethod.SUBTITLE_ONLY)) {
            throw new IllegalArgumentException("subtitle-only method contradicts allowSubtitleOnly=false");
        }
        if (!allowLiveSynthesis && copied.contains(SpeechResolutionMethod.LIVE_DYNAMIC_SYNTHESIS)) {
            throw new IllegalArgumentException("live method contradicts allowLiveSynthesis=false");
        }
        if (maxSegmentCount < 1) {
            throw new IllegalArgumentException("maxSegmentCount must be positive");
        }
        allowedMethods = Collections.unmodifiableSet(copied);
    }

    public static ResolutionPolicy standard() {
        return new ResolutionPolicy(
                EnumSet.of(
                        SpeechResolutionMethod.CACHED_DYNAMIC_SYNTHESIS,
                        SpeechResolutionMethod.LIVE_DYNAMIC_SYNTHESIS,
                        SpeechResolutionMethod.SUBTITLE_ONLY),
                false, true, true, false, false, 16);
    }

    public boolean allows(SpeechResolutionMethod method) {
        return allowedMethods.contains(method);
    }
}
