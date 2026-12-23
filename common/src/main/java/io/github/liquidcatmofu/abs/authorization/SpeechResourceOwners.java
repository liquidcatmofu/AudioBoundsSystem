package io.github.liquidcatmofu.abs.authorization;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Recovers the original registrant from the existing append-only audit history. No new persisted
 * owner field or schema migration is introduced; data without a reliable player registration
 * event remains owner-unknown.
 */
public final class SpeechResourceOwners {
    /** Audit detail added only for a newly created asset, never for a subsequent edit. */
    public static final String REGISTRATION_DETAIL = "registration";
    public static final String REGISTRATION_TRUE = "true";

    private SpeechResourceOwners() {}

    public static void markRegistration(java.util.Map<String, String> details) {
        if (details != null) details.put(REGISTRATION_DETAIL, REGISTRATION_TRUE);
    }

    public static Optional<UUID> catalogRegistrant(ManagementStateSnapshot snapshot, String persistenceId) {
        if (snapshot == null || persistenceId == null || persistenceId.isBlank()) return Optional.empty();
        for (SpeechAuditEvent event : snapshot.auditEvents()) {
            if (event.actor().type() != SpeechActorType.PLAYER) continue;
            if (!"catalog.register".equals(event.action())) continue;
            if (!persistenceId.equals(event.targetId())) continue;
            if (!isRegistration(event)) continue;
            UUID player = playerId(event.actor());
            if (player != null) return Optional.of(player);
        }
        return Optional.empty();
    }

    public static Optional<UUID> pronunciationRegistrant(ManagementStateSnapshot snapshot,
                                                         String semanticId, Locale locale) {
        if (snapshot == null || semanticId == null || locale == null) return Optional.empty();
        String localeTag = locale.toLanguageTag();
        for (SpeechAuditEvent event : snapshot.auditEvents()) {
            if (event.actor().type() != SpeechActorType.PLAYER) continue;
            if (!"pronunciation.edit".equals(event.action())) continue;
            if (!semanticId.equals(event.targetId())) continue;
            if (!localeTag.equals(event.details().get("locale"))) continue;
            if (!isRegistration(event)) continue;
            UUID player = playerId(event.actor());
            if (player != null) return Optional.of(player);
        }
        return Optional.empty();
    }

    private static boolean isRegistration(SpeechAuditEvent event) {
        return REGISTRATION_TRUE.equals(event.details().get(REGISTRATION_DETAIL));
    }

    private static UUID playerId(SpeechActorRef actor) {
        try {
            return UUID.fromString(actor.subjectId());
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
