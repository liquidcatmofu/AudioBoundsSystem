package io.github.liquidcatmofu.abs.authorization;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Compatibility facade for the old organization service name. The detailed implementation now
 * lives in the optional ABS Permissions addon; calls are forwarded to the registered session.
 */
public final class OrganizationManagementService implements OrganizationManagement {
    public OrganizationManagementService() {}

    public OrganizationManagementService(SpeechAuthorizationService ignored) {}

    private static OrganizationManagement delegate() {
        SpeechAuthorizationServiceRegistry.requireFeature("organization");
        return SpeechAuthorizationServiceRegistry.management().organizations();
    }

    public Organization create(SpeechActorRef actor, boolean operator, OrganizationId id, String name)
            throws IOException {
        return delegate().create(actor, operator, id, name);
    }

    public Organization archive(SpeechActorRef actor, boolean operator, OrganizationId id, String reason)
            throws IOException {
        return delegate().archive(actor, operator, id, reason);
    }

    public OrganizationMembership setMembership(SpeechActorRef actor, boolean operator, OrganizationId id,
                                                UUID player, Set<OrganizationRole> roles, Instant now)
            throws IOException {
        return delegate().setMembership(actor, operator, id, player, roles, now);
    }

    public OrganizationMembership setMembership(SpeechActorRef actor, boolean operator, OrganizationId id,
                                                UUID player, Set<OrganizationRole> roles,
                                                Set<OrganizationRole> expectedRoles, Instant now)
            throws IOException {
        return delegate().setMembership(actor, operator, id, player, roles, expectedRoles, now);
    }

    public void removeMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player,
                                 Instant now, String reason) throws IOException {
        delegate().removeMembership(actor, operator, id, player, now, reason);
    }

    public void removeMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player,
                                 Instant now, String reason, Set<OrganizationRole> expectedRoles)
            throws IOException {
        delegate().removeMembership(actor, operator, id, player, now, reason, expectedRoles);
    }

    public List<OrganizationMembership> listMemberships(SpeechActorRef actor, boolean operator,
                                                        OrganizationId id, Instant now) {
        return delegate().listMemberships(actor, operator, id, now);
    }
}
