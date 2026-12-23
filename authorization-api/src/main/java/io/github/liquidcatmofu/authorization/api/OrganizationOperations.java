package io.github.liquidcatmofu.authorization.api;
import io.github.liquidcatmofu.abs.authorization.*;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
public interface OrganizationOperations {
    Organization create(SpeechActorRef actor, boolean operator, OrganizationId id, String displayName) throws IOException;
    Organization archive(SpeechActorRef actor, boolean operator, OrganizationId id, String reason) throws IOException;
    default Membership setMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player,
                                     Set<String> roles, Instant now) throws IOException {
        return setMembership(actor, operator, id, player, roles, null, now);
    }
    Membership setMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player,
                             Set<String> roles, Set<String> expectedRoles, Instant now) throws IOException;
    default void removeMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player,
                                  Instant now, String reason) throws IOException {
        removeMembership(actor, operator, id, player, now, reason, null);
    }
    void removeMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player,
                          Instant now, String reason, Set<String> expectedRoles) throws IOException;
    List<Membership> listMemberships(SpeechActorRef actor, boolean operator, OrganizationId id, Instant now);
}
