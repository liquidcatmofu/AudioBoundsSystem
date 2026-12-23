package io.github.liquidcatmofu.abs.authorization;
import java.io.IOException;
import java.time.*;
import java.util.*;
/** ABS-facing management contract; implementations are assembled at server registration. */
public interface OrganizationManagement {
    Organization create(SpeechActorRef actor, boolean operator, OrganizationId id, String name) throws IOException;
    Organization archive(SpeechActorRef actor, boolean operator, OrganizationId id, String reason) throws IOException;
    OrganizationMembership setMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player, Set<OrganizationRole> roles, Instant now) throws IOException;
    OrganizationMembership setMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player,
                                         Set<OrganizationRole> roles, Set<OrganizationRole> expectedRoles,
                                         Instant now) throws IOException;
    void removeMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player, Instant now, String reason) throws IOException;
    void removeMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player,
                          Instant now, String reason, Set<OrganizationRole> expectedRoles) throws IOException;
    List<OrganizationMembership> listMemberships(SpeechActorRef actor, boolean operator, OrganizationId id, Instant now);
}
