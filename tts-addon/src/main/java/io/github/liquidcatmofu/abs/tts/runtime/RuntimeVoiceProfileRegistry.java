package io.github.liquidcatmofu.abs.tts.runtime;

import io.github.liquidcatmofu.abs.speech.VoiceProfileId;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Programmatic profile seam; file-backed administrator profiles are added with Catalog persistence. */
public final class RuntimeVoiceProfileRegistry {
    private static final Map<VoiceProfileId, RuntimeVoiceProfile> PROFILES = new ConcurrentHashMap<>();

    private RuntimeVoiceProfileRegistry() {}

    public static void register(RuntimeVoiceProfile profile) {
        if (profile == null) throw new IllegalArgumentException("profile is required");
        PROFILES.put(profile.id(), profile);
    }

    public static void remove(VoiceProfileId id) {
        if (id != null) PROFILES.remove(id);
    }

    public static Optional<RuntimeVoiceProfile> resolve(VoiceProfileId id) {
        if (id == null) return Optional.empty();
        RuntimeVoiceProfile registered = PROFILES.get(id);
        if (registered != null) return Optional.of(registered);

        // Milestone 1 compatibility profile: "providerId/speakerId".
        String value = id.value();
        int separator = value.indexOf('/');
        if (separator < 1 || separator == value.length() - 1 || value.indexOf('/', separator + 1) >= 0) {
            return Optional.empty();
        }
        return Optional.of(new RuntimeVoiceProfile(
                id, value.substring(0, separator), value.substring(separator + 1), Map.of(), 0));
    }
}
