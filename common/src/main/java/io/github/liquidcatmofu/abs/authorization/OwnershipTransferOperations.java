package io.github.liquidcatmofu.abs.authorization;
import java.io.IOException;
import java.time.*;
import java.util.*;
/** ABS-facing management contract; implementations are assembled at server registration. */
public interface OwnershipTransferOperations {
    OwnershipTransferRequest request(
            SpeechActorRef actor,
            boolean operator,
            WorldObjectIdentity identity,
            WorldObjectOwner target,
            Instant now,
            Duration expiry
    ) throws IOException;
    OwnershipTransferRequest accept(UUID requestId, SpeechActorRef actor,
                                           boolean operator, Instant now) throws IOException;
    OwnershipTransferRequest reject(UUID requestId, SpeechActorRef actor,
                                           boolean operator, Instant now, String reason) throws IOException;
    OwnershipTransferRequest cancel(UUID requestId, SpeechActorRef actor,
                                           boolean operator, Instant now) throws IOException;
    List<OwnershipTransferRequest> expireDue(SpeechActorRef systemActor, Instant now) throws IOException;
    WorldObjectIdentity complete(UUID requestId, SpeechActorRef systemActor,
                                        WorldObjectIdentity currentIdentity, Instant now) throws IOException;
    WorldObjectIdentity completeWithOperatorOverride(
            UUID requestId,
            SpeechActorRef operatorActor,
            boolean operator,
            WorldObjectIdentity currentIdentity,
            Instant now,
            String reason
    ) throws IOException;
    List<OwnershipTransferRequest> completedFor(WorldObjectId objectId);
    List<OwnershipTransferRequest> visibleActive(
            SpeechActorRef actor, boolean operator, Instant now);
}
