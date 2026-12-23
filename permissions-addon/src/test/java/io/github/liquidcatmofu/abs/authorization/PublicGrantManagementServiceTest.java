package io.github.liquidcatmofu.abs.authorization;
import io.github.liquidcatmofu.abs.permissions.PermissionsAuthorizationService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PublicGrantManagementServiceTest {
    private static final Instant NOW = Instant.parse("2026-08-07T01:02:03Z");
    private static final SpeechActorRef OPERATOR = SpeechActorRef.player(
            UUID.fromString("99cb5037-9a78-4569-bc77-b3dc1c394952"));

    @TempDir
    Path temporaryDirectory;

    @BeforeEach
    void setUp() throws IOException {
        ManagementState.resetForTests(Clock.fixed(NOW, ZoneOffset.UTC));
        ManagementState.init(temporaryDirectory);
    }

    @Test
    void operatorCanCreateListAndRevokeAuditedPublicGrant() throws IOException {
        io.github.liquidcatmofu.abs.permissions.PublicGrantManagementService service = new io.github.liquidcatmofu.abs.permissions.PublicGrantManagementService();
        SpeechActorRef automation = new SpeechActorRef(
                SpeechActorType.AUTOMATION, "cc_tweaked", "computer-7");
        AuthorizationGrant created = service.grant(OPERATOR, true, automation,
                Set.of(SpeechPermission.SPEECH_SYNTHESIZE, SpeechPermission.PREPARATION_JOB_MANAGE),
                NOW, Optional.of(NOW.plusSeconds(3600)), Optional.of("駅案内生成"));

        assertEquals(List.of(created), service.list(OPERATOR, true));
        assertEquals("public.grant.created", ManagementState.snapshot().auditEvents().get(0).action());
        assertEquals("駅案内生成", ManagementState.snapshot().auditEvents().get(0).details().get("reason"));

        AuthorizationGrant revoked = service.revoke(OPERATOR, true, created.grantId(),
                Optional.of("連携停止"));
        assertEquals(created, revoked);
        assertTrue(service.list(OPERATOR, true).isEmpty());
        assertEquals("public.grant.revoked", ManagementState.snapshot().auditEvents().get(1).action());
    }

    @Test
    void nonOperatorCannotManageAndWorldObjectPermissionsAreRejected() {
        io.github.liquidcatmofu.abs.permissions.PublicGrantManagementService service = new io.github.liquidcatmofu.abs.permissions.PublicGrantManagementService();
        SpeechActorRef player = SpeechActorRef.player(UUID.randomUUID());
        assertThrows(SecurityException.class, () -> service.grant(
                player, false, new SpeechActorRef(SpeechActorType.INTEGRATION, "cc", "computer-1"),
                Set.of(SpeechPermission.SPEECH_VIEW), NOW, Optional.empty(), Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> service.grant(
                OPERATOR, true, player, Set.of(SpeechPermission.WORLD_OBJECT_BREAK), NOW,
                Optional.empty(), Optional.empty()));
    }

    @Test
    void anonymousAndSystemActorsCannotReceivePublicGrant() {
        io.github.liquidcatmofu.abs.permissions.PublicGrantManagementService service = new io.github.liquidcatmofu.abs.permissions.PublicGrantManagementService();
        assertThrows(IllegalArgumentException.class, () -> service.grant(
                OPERATOR, true, SpeechActorRef.anonymous("legacy"), Set.of(SpeechPermission.SPEECH_VIEW),
                NOW, Optional.empty(), Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> service.grant(
                OPERATOR, true, new SpeechActorRef(SpeechActorType.SYSTEM, "abs", "job"),
                Set.of(SpeechPermission.SPEECH_VIEW), NOW, Optional.empty(), Optional.empty()));
    }
}
