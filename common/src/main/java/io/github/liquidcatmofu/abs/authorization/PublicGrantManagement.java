package io.github.liquidcatmofu.abs.authorization;
import java.io.IOException;
import java.time.*;
import java.util.*;
/** ABS-facing management contract; implementations are assembled at server registration. */
public interface PublicGrantManagement {
    AuthorizationGrant grant(SpeechActorRef operator,
                                    boolean operatorAuthority,
                                    SpeechActorRef subject,
                                    Set<SpeechPermission> permissions,
                                    Instant now,
                                    Optional<Instant> expiresAt,
                                    Optional<String> reason) throws IOException;
    AuthorizationGrant revoke(SpeechActorRef operator,
                                     boolean operatorAuthority,
                                     UUID grantId,
                                     Optional<String> reason) throws IOException;
    List<AuthorizationGrant> list(SpeechActorRef operator, boolean operatorAuthority);
}
