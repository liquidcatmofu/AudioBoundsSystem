package io.github.liquidcatmofu.abs.authorization;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OrganizationArchiveConfirmationsTest {
    private static final Instant NOW = Instant.parse("2026-08-05T04:00:00Z");
    private static final OrganizationId ORGANIZATION = new OrganizationId("metro_a");
    private static final SpeechActorRef ACTOR = SpeechActorRef.player(UUID.randomUUID());

    @Test
    void confirmationIsActorBoundSingleUseAndCarriesReason() {
        OrganizationArchiveConfirmations confirmations = new OrganizationArchiveConfirmations();
        var pending = confirmations.request(ACTOR, ORGANIZATION, "company closed", NOW);

        assertThrows(SecurityException.class, () -> confirmations.confirm(
                SpeechActorRef.player(UUID.randomUUID()), ORGANIZATION, pending.token(), NOW));
        assertEquals("company closed", confirmations.confirm(
                ACTOR, ORGANIZATION, pending.token(), NOW).reason());
        assertThrows(SecurityException.class, () -> confirmations.confirm(
                ACTOR, ORGANIZATION, pending.token(), NOW));
    }

    @Test
    void expiredConfirmationCannotBeUsed() {
        OrganizationArchiveConfirmations confirmations = new OrganizationArchiveConfirmations();
        var pending = confirmations.request(ACTOR, ORGANIZATION, "company closed", NOW);

        assertThrows(IllegalStateException.class, () -> confirmations.confirm(
                ACTOR, ORGANIZATION, pending.token(),
                NOW.plus(OrganizationArchiveConfirmations.DEFAULT_LIFETIME)));
    }
}
