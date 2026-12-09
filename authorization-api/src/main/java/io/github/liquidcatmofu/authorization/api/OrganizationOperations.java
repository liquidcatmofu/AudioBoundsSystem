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
    Membership setMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player,
                             Set<String> roles, Instant now) throws IOException;
    void removeMembership(SpeechActorRef actor, boolean operator, OrganizationId id, UUID player,
                          Instant now, String reason) throws IOException;
    List<Membership> listMemberships(SpeechActorRef actor, boolean operator, OrganizationId id, Instant now);
}
